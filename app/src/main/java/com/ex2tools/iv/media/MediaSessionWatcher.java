package com.ex2tools.iv.media;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.KeyEvent;

import com.ex2tools.iv.LogStore;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Наблюдатель активной медиа-сессии для плавающего плеера. */
public final class MediaSessionWatcher {

    public static final class Snapshot {
        public final boolean hasSession;
        public final String title;
        public final String artist;
        public final String album;
        public final String packageName;
        public final Bitmap artwork;
        public final boolean playing;
        public final String artworkUri;

        Snapshot(boolean hasSession, String title, String artist, String album,
                 String packageName, Bitmap artwork, boolean playing) {
            this(hasSession, title, artist, album, packageName, artwork, playing, "");
        }

        Snapshot(boolean hasSession, String title, String artist, String album,
                 String packageName, Bitmap artwork, boolean playing, String artworkUri) {
            this.hasSession = hasSession;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.packageName = packageName == null ? "" : packageName;
            this.artwork = artwork;
            this.playing = playing;
            this.artworkUri = artworkUri == null ? "" : artworkUri;
        }
    }

    private static final Snapshot EMPTY = new Snapshot(false, "", "", "", "", null, false);
    private static final long REFRESH_MS = 1500L;
    private static final long ART_RETRY_MS = 30_000L;
    private static final Object LOCK = new Object();
    private static final Object ART_LOCK = new Object();
    private static volatile Snapshot snapshot = EMPTY;
    private static MediaSessionManager sessions;
    private static MediaController controller;
    private static MediaController.Callback controllerCallback;
    private static volatile Handler handler;
    private static volatile Context appContext;
    private static Runnable onChange;
    private static final CopyOnWriteArrayList<Runnable> listeners = new CopyOnWriteArrayList<>();
    private static String lastSessions;
    private static String lastChosen;
    private static boolean started;

    // Обложки, которые виджет загружает сам по artworkUri из метаданных сессии
    // (Yandex Music Lite и др. часто отдают обложку только ссылкой).
    private static final LruCache<String, Bitmap> artCache = new LruCache<String, Bitmap>(24 * 1024) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };
    private static final HashMap<String, Long> artTried = new HashMap<>();
    private static final HashSet<String> artPending = new HashSet<>();
    private static final ExecutorService artExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ex2-artwork");
        t.setDaemon(true);
        return t;
    });

    private MediaSessionWatcher() {
    }

    public static void start(Context c, Runnable listener) {
        synchronized (LOCK) {
            if (listener != null) onChange = listener;
            if (started) {
                refresh();
                return;
            }
            appContext = c.getApplicationContext();
            handler = new Handler(Looper.getMainLooper());
            EcarxMediaCenterClient.start(appContext, MediaSessionWatcher::postUpdate);
            sessions = (MediaSessionManager) appContext.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (sessions == null) {
                LogStore.add(appContext, "media watcher: no MediaSessionManager");
                return;
            }
            try {
                sessions.addOnActiveSessionsChangedListener(sessionsListener, null);
                started = true;
                LogStore.add(appContext, "media watcher started");
                refresh();
                handler.postDelayed(ticker, REFRESH_MS);
            } catch (Throwable t) {
                LogStore.add(appContext, "media watcher start failed: " + t);
            }
        }
    }

    public static void stop() {
        synchronized (LOCK) {
            started = false;
            onChange = null;
            listeners.clear();
            EcarxMediaCenterClient.stop();
            Handler h = handler;
            if (h != null) h.removeCallbacks(ticker);
            if (controller != null) {
                try {
                    controller.unregisterCallback(controllerCallback);
                } catch (Throwable ignored) {
                }
            }
            controller = null;
            controllerCallback = null;
            synchronized (ART_LOCK) {
                artPending.clear();
                artTried.clear();
            }
            if (sessions != null) {
                try {
                    sessions.removeOnActiveSessionsChangedListener(sessionsListener);
                } catch (Throwable ignored) {
                }
            }
            sessions = null;
            handler = null;
            lastSessions = null;
            lastChosen = null;
            snapshot = EMPTY;
        }
    }

    public static Snapshot snapshot() {
        return snapshot;
    }

    public static boolean isStarted() {
        return started;
    }

    public static void addListener(Runnable listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public static void removeListener(Runnable listener) {
        listeners.remove(listener);
    }

    public static void togglePlayPause() {
        togglePlayPause(appContext);
    }

    public static void togglePlayPause(Context context) {
        controlPlayback(context, false, true);
    }

    /** Explicit play (used by scenario action «Плей»). */
    public static void play(Context context) {
        controlPlayback(context, true, false);
    }

    /** Explicit pause (used by scenario action «Пауза»). */
    public static void pause(Context context) {
        controlPlayback(context, false, false);
    }

    /**
     * Управление воспроизведением. Ключ отправляется именно той сессии, которая
     * сейчас показана в виджете/выбрана наблюдателем (а не первой попавшейся
     * активной): иначе после паузы, когда «играющей» сессии нет, команда Play
     * уходила в чужую сессию (например, Bluetooth AVRCP), и музыка не запускалась.
     */
    private static void controlPlayback(Context context, boolean play, boolean toggle) {
        Context c = context != null ? context.getApplicationContext() : appContext;
        refresh();
        Snapshot current = snapshot;
        boolean wantPlay = toggle ? !(current != null && current.playing) : play;
        if (useNativeMediaKeys(current)) {
            int nativeKey = toggle ? KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    : (wantPlay ? KeyEvent.KEYCODE_MEDIA_PLAY : KeyEvent.KEYCODE_MEDIA_PAUSE);
            if (EcarxMediaCenterClient.sendMediaKey(nativeKey)) return;
        }
        int key = wantPlay ? KeyEvent.KEYCODE_MEDIA_PLAY : KeyEvent.KEYCODE_MEDIA_PAUSE;
        // 1) Медиа-клавиша в выбранную сессию (для Bluetooth AVRCP это основной путь).
        if (c != null && dispatchMediaButton(c, key)) return;
        // 2) TransportControls выбранной сессии (Media3/ExoPlayer: Yandex Music и др.).
        MediaController ctrl = controller;
        if (ctrl != null) {
            try {
                if (wantPlay) ctrl.getTransportControls().play();
                else ctrl.getTransportControls().pause();
                LogStore.add(c, "media transport " + (wantPlay ? "play" : "pause")
                        + " -> " + packageOf(ctrl));
                return;
            } catch (Throwable t) {
                LogStore.add(c, "media transport failed: " + t);
            }
        }
        // 3) Инъекция системной медиа-клавиши и общий fallback.
        if (c != null && dispatchMediaButton(c, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) return;
        if (c != null && injectMediaKey(c, wantPlay ? KeyEvent.KEYCODE_MEDIA_PLAY
                : KeyEvent.KEYCODE_MEDIA_PAUSE)) return;
        if (c != null) sendKey(c, key);
    }

    private static boolean useNativeMediaKeys(Snapshot current) {
        if (current == null) return false;
        return isRadioSelected() || isNativeUsbOrDabSelected()
                || isNativeSource(current.packageName);
    }

    /**
     * Отправляет медиа-клавишу в сессию текущего плеера. Приоритет:
     * 1) сессия, выбранная наблюдателем (даже на паузе и даже если её нет в
     *    списке «активных»); 2) играющая сессия; 3) сессия с названием трека;
     * 4) первая не-системная; системные (SystemUI, Telecom) и ecarx — в конце.
     */
    private static boolean dispatchMediaButton(Context context, int keyCode) {
        if (context == null) return false;
        try {
            MediaController best = pickTargetController(context);
            if (best == null) return false;
            long now = SystemClock.uptimeMillis();
            best.dispatchMediaButtonEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_DOWN, keyCode, 0));
            best.dispatchMediaButtonEvent(new KeyEvent(now, now + 1,
                    KeyEvent.ACTION_UP, keyCode, 0));
            LogStore.add(context, "media key dispatchMediaButton " + keyCode + " -> "
                    + packageOf(best));
            return true;
        } catch (Throwable t) {
            LogStore.add(context, "media dispatchMediaButton failed: " + t);
            return false;
        }
    }

    private static MediaController pickTargetController(Context context) {
        MediaController current = controller;
        String currentPkg = packageOf(current);
        if (current != null && !isIgnoredSession(currentPkg)) return current;
        try {
            MediaSessionManager manager = (MediaSessionManager) context
                    .getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (manager == null) return null;
            List<MediaController> active = manager.getActiveSessions(null);
            if (active == null || active.isEmpty()) return null;
            MediaController withMeta = null;
            MediaController other = null;
            MediaController ecarx = null;
            for (MediaController candidate : active) {
                if (candidate == null) continue;
                String pkg = packageOf(candidate);
                if (pkg == null || pkg.isEmpty() || isIgnoredSession(pkg)) continue;
                if ("ecarx.xsf.mediacenter".equals(pkg)) {
                    if (ecarx == null) ecarx = candidate;
                    continue;
                }
                if (isPlaying(candidate)) return candidate;
                MediaMetadata meta = null;
                try {
                    meta = candidate.getMetadata();
                } catch (Throwable ignored) {
                }
                boolean hasMeta = meta != null
                        && (!text(meta, MediaMetadata.METADATA_KEY_TITLE).isEmpty()
                        || !text(meta, MediaMetadata.METADATA_KEY_ARTIST).isEmpty());
                if (hasMeta && withMeta == null) withMeta = candidate;
                if (other == null) other = candidate;
            }
            if (withMeta != null) return withMeta;
            if (other != null) return other;
            return ecarx;
        } catch (Throwable t) {
            LogStore.add(context, "media pick target failed: " + t);
            return null;
        }
    }

    private static boolean isIgnoredSession(String pkg) {
        return pkg == null || pkg.isEmpty()
                || pkg.equals("com.android.systemui")
                || pkg.equals("com.android.server.telecom")
                || pkg.equals("com.android.telecom");
    }

    private static String packageOf(MediaController c) {
        if (c == null) return "";
        try {
            String pkg = c.getPackageName();
            return pkg == null ? "" : pkg;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Инъекция медиа-клавиши через InputManager (требует INJECT_EVENTS, есть у
     * platform-подписи). Событие проходит штатный путь PhoneWindowManager ->
     * MediaSessionService, как нажатие кнопки на руле.
     */
    private static boolean injectMediaKey(Context context, int keyCode) {
        if (context == null) return false;
        try {
            Class<?> imClass = Class.forName("android.hardware.input.InputManager");
            Object im = imClass.getMethod("getInstance").invoke(null);
            if (im == null) {
                LogStore.add(context, "media key inject: InputManager is null");
                return false;
            }
            Class<?> eventClass = Class.forName("android.view.InputEvent");
            java.lang.reflect.Method inject = imClass.getMethod(
                    "injectInputEvent", eventClass, int.class);
            long now = android.os.SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0);
            KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0);
            // WAIT_FOR_FINISH (1) — как у системной команды `input keyevent`.
            Object r1 = inject.invoke(im, down, 1);
            Object r2 = inject.invoke(im, up, 1);
            boolean ok = Boolean.TRUE.equals(r1) && Boolean.TRUE.equals(r2);
            LogStore.add(context, "media key inject " + keyCode + " -> " + r1 + "/" + r2);
            return ok;
        } catch (Throwable t) {
            LogStore.add(context, "media key inject failed: " + t);
            return false;
        }
    }

    /** Open the currently playing player app (used by the floating player). */
    public static boolean launchCurrentPlayer(Context context) {
        if (context == null) return false;
        MediaController current = controller;
        if (current == null) {
            refresh();
            current = controller;
        }
        if (current != null) {
            try {
                PendingIntent pi = current.getSessionActivity();
                if (pi != null) {
                    pi.send();
                    return true;
                }
            } catch (Throwable ignored) {
            }
            try {
                Intent launch = context.getPackageManager()
                        .getLaunchIntentForPackage(current.getPackageName());
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launch);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        Snapshot value = snapshot;
        if (value != null && !value.packageName.isEmpty()) {
            try {
                Intent launch = context.getPackageManager()
                        .getLaunchIntentForPackage(value.packageName);
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(launch);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    public static void next() {
        next(appContext);
    }

    public static void next(Context context) {
        Context c = context != null ? context.getApplicationContext() : appContext;
        refresh();
        if (useNativeMediaKeys(snapshot)) {
            if (EcarxMediaCenterClient.sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)) return;
        }
        if (c != null && dispatchMediaButton(c, KeyEvent.KEYCODE_MEDIA_NEXT)) return;
        MediaController ctrl = controller;
        if (ctrl != null) {
            try {
                ctrl.getTransportControls().skipToNext();
                return;
            } catch (Throwable ignored) {
            }
        }
        sendKey(c, KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    public static void previous() {
        previous(appContext);
    }

    public static void previous(Context context) {
        Context c = context != null ? context.getApplicationContext() : appContext;
        refresh();
        if (useNativeMediaKeys(snapshot)) {
            if (EcarxMediaCenterClient.sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)) return;
        }
        if (c != null && dispatchMediaButton(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS)) return;
        MediaController ctrl = controller;
        if (ctrl != null) {
            try {
                ctrl.getTransportControls().skipToPrevious();
                return;
            } catch (Throwable ignored) {
            }
        }
        sendKey(c, KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    private static final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            controllers -> refresh();

    private static MediaController.Callback newControllerCallback(final MediaController owner) {
        return new MediaController.Callback() {
            @Override
            public void onMetadataChanged(MediaMetadata metadata) {
                if (controller == owner) postUpdate();
            }

            @Override
            public void onPlaybackStateChanged(PlaybackState state) {
                if (controller == owner) postUpdate();
            }

            @Override
            public void onSessionDestroyed() {
                if (controller == owner) {
                    controller = null;
                    controllerCallback = null;
                    lastChosen = null;
                    refresh();
                }
            }
        };
    }

    private static void postUpdate() {
        Handler h = handler;
        if (h == null) return;
        h.post(MediaSessionWatcher::updateSnapshot);
    }

    private static final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            Handler h = handler;
            if (h == null || !started) return;
            try {
                refresh();
            } catch (Throwable t) {
                LogStore.add(appContext, "media watcher tick failed: " + t);
            }
            h.postDelayed(this, REFRESH_MS);
        }
    };

    private static void refresh() {
        Handler h = handler;
        if (h == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            h.post(MediaSessionWatcher::refresh);
            return;
        }
        MediaSessionManager manager = sessions;
        if (manager == null) {
            setEmpty();
            return;
        }
        List<MediaController> active;
        try {
            active = manager.getActiveSessions(null);
        } catch (Throwable t) {
            LogStore.add(appContext, "media watcher sessions failed: " + t);
            return;
        }
        if (active == null) active = new ArrayList<>();
        StringBuilder signature = new StringBuilder();
        for (MediaController candidate : active) {
            if (candidate == null) continue;
            try {
                signature.append(candidate.getPackageName()).append('/')
                        .append(candidate.getTag()).append(':')
                        .append(stateOf(candidate)).append(';');
            } catch (Throwable ignored) {
            }
        }
        if (!signature.toString().equals(lastSessions)) {
            lastSessions = signature.toString();
            LogStore.add(appContext, "media sessions: " + lastSessions);
        }
        MediaController chosen = null;
        if (controller != null && isPlaying(controller)) {
            chosen = controller;
        }
        if (chosen == null) {
            for (MediaController candidate : active) {
                if (candidate == null || isIgnoredSession(packageOf(candidate))) continue;
                if (isPlaying(candidate)) {
                    chosen = candidate;
                    if (!"ecarx.xsf.mediacenter".equals(packageOf(candidate))) break;
                }
            }
        }
        // Текущая выбранная сессия (например, Yandex Music на паузе) остаётся
        // выбранной, пока её не вытеснит реально играющая другая сессия.
        if (chosen == null && controller != null
                && !isIgnoredSession(packageOf(controller))) {
            chosen = controller;
        }
        if (chosen == null) {
            MediaController withMeta = null;
            MediaController other = null;
            MediaController ecarx = null;
            for (MediaController candidate : active) {
                if (candidate == null) continue;
                String pkg = packageOf(candidate);
                if (isIgnoredSession(pkg)) continue;
                if ("ecarx.xsf.mediacenter".equals(pkg)) {
                    if (ecarx == null) ecarx = candidate;
                    continue;
                }
                if (withMeta == null) {
                    try {
                        MediaMetadata meta = candidate.getMetadata();
                        if (meta != null
                                && (!text(meta, MediaMetadata.METADATA_KEY_TITLE).isEmpty()
                                || !text(meta, MediaMetadata.METADATA_KEY_ARTIST).isEmpty())) {
                            withMeta = candidate;
                        }
                    } catch (Throwable ignored) {
                    }
                }
                if (other == null) other = candidate;
            }
            chosen = withMeta != null ? withMeta : (other != null ? other : ecarx);
        }
        if (chosen != null && controller != null && sameSession(controller, chosen)) {
            chosen = controller;
        }
        if (chosen != controller) {
            if (controller != null) {
                try {
                    controller.unregisterCallback(controllerCallback);
                } catch (Throwable ignored) {
                }
            }
            controller = chosen;
            controllerCallback = null;
            if (controller != null) {
                try {
                    controllerCallback = newControllerCallback(controller);
                    controller.registerCallback(controllerCallback, h);
                } catch (Throwable t) {
                    LogStore.add(appContext, "media watcher callback failed: " + t);
                }
            }
        }
        updateSnapshot();
    }

    private static boolean containsSession(List<MediaController> active, MediaController target) {
        if (target == null) return false;
        for (MediaController candidate : active) {
            if (candidate == null) continue;
            if (sameSession(candidate, target)) return true;
        }
        return false;
    }

    private static boolean sameSession(MediaController first, MediaController second) {
        if (first == null || second == null) return false;
        if (first == second) return true;
        try {
            return first.getSessionToken().equals(second.getSessionToken());
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean isPlaying(MediaController controller) {
        if (controller == null) return false;
        try {
            PlaybackState state = controller.getPlaybackState();
            return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                    || state.getState() == PlaybackState.STATE_BUFFERING);
        } catch (Throwable t) {
            return false;
        }
    }

    private static int stateOf(MediaController controller) {
        try {
            PlaybackState state = controller.getPlaybackState();
            return state == null ? -1 : state.getState();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static void updateSnapshot() {
        Snapshot standard = standardSnapshot();
        Snapshot nativeSnapshot = EcarxMediaCenterClient.snapshot();
        Snapshot next = choose(standard, nativeSnapshot);
        if (next == null) {
            setEmpty();
            return;
        }
        String chosenKey = next.packageName + "|" + next.title + "|" + next.artist
                + "|" + next.playing + "|" + next.artworkUri;
        if (!chosenKey.equals(lastChosen)) {
            lastChosen = chosenKey;
            LogStore.add(appContext, "media chosen=" + next.packageName + " title=" + next.title
                    + " artist=" + next.artist + " playing=" + next.playing);
        }
        Snapshot previous = snapshot;
        boolean sameArtwork = previous.artwork == next.artwork
                || (previous.artwork != null && next.artwork != null
                && previous.artwork.sameAs(next.artwork));
        if (previous.hasSession == true
                && previous.title.equals(next.title)
                && previous.artist.equals(next.artist)
                && previous.album.equals(next.album)
                && previous.packageName.equals(next.packageName)
                && previous.playing == next.playing
                && previous.artworkUri.equals(next.artworkUri)
                && sameArtwork) {
            return;
        }
        snapshot = next;
        notifyChange();
    }

    private static Snapshot standardSnapshot() {
        MediaController c = controller;
        if (c == null) return null;
        MediaMetadata meta = null;
        PlaybackState state = null;
        try {
            meta = c.getMetadata();
            state = c.getPlaybackState();
        } catch (Throwable ignored) {
        }
        String title = text(meta, MediaMetadata.METADATA_KEY_TITLE);
        if (title.isEmpty()) title = text(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        String artist = text(meta, MediaMetadata.METADATA_KEY_ARTIST);
        if (artist.isEmpty()) artist = text(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        if (artist.isEmpty()) artist = text(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        String album = text(meta, MediaMetadata.METADATA_KEY_ALBUM);
        String artUri = uriText(meta, MediaMetadata.METADATA_KEY_ALBUM_ART_URI);
        if (artUri.isEmpty()) artUri = uriText(meta, MediaMetadata.METADATA_KEY_ART_URI);
        if (artUri.isEmpty()) artUri = uriText(meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
        Bitmap artwork = artwork(meta, artUri);
        boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        String pkg;
        try {
            pkg = c.getPackageName();
        } catch (Throwable t) {
            pkg = "";
        }
        return new Snapshot(true, title, artist, album, pkg, artwork, playing, artUri);
    }

    private static Snapshot choose(Snapshot standard, Snapshot nativeSnapshot) {
        boolean standardOk = standard != null && standard.hasSession;
        boolean nativeOk = nativeSnapshot != null && nativeSnapshot.hasSession;
        boolean standardBluetooth = standardOk
                && "com.android.bluetooth".equals(standard.packageName);
        // A third-party player (Yandex, Spotify, YouTube Music) owns the standard
        // MediaSession; native Ecarx data must not overwrite it.
        if (standardOk && standard.playing && !isNativeSource(standard.packageName)) {
            if (!standardBluetooth) return standard;
            boolean standardHasInfo = !standard.title.isEmpty() || standard.artwork != null;
            if (nativeOk && nativeSnapshot.playing && !standardHasInfo) return nativeSnapshot;
            return standard;
        }
        if (nativeOk && nativeSnapshot.playing) {
            return nativeSnapshot;
        }
        // The stock BT A2DP session often stays active but paused while the
        // native radio is the focused source. Do not show that stale BT track.
        if (nativeOk && standardBluetooth) {
            return nativeSnapshot;
        }
        if (standardOk) {
            return standard;
        }
        return nativeOk ? nativeSnapshot : null;
    }

    private static boolean isRadioSelected() {
        Snapshot current = snapshot;
        return current != null
                && "com.flyme.auto.localmusic.radio".equals(current.packageName);
    }

    private static boolean isNativeUsbOrDabSelected() {
        Snapshot current = snapshot;
        if (current == null) return false;
        String pkg = current.packageName;
        return "com.flyme.auto.localmusic.usb".equals(pkg)
                || "com.flyme.auto.localmusic".equals(pkg)
                || pkg.startsWith("com.geely.dab");
    }

    private static boolean isNativeSource(String packageName) {
        if (packageName == null) return false;
        return packageName.startsWith("com.flyme.auto.localmusic.")
                || packageName.equals("com.geely.dab")
                || packageName.startsWith("com.geely.dab.");
    }

    private static void setEmpty() {
        if (!snapshot.hasSession) return;
        snapshot = EMPTY;
        lastChosen = null;
        notifyChange();
    }

    private static void notifyChange() {
        Runnable listener = onChange;
        if (listener != null) listener.run();
        for (Runnable extra : listeners) {
            try {
                extra.run();
            } catch (Throwable ignored) {
            }
        }
    }

    public static boolean isRadioPackage(String packageName) {
        if (packageName == null) return false;
        return "com.flyme.auto.localmusic.radio".equals(packageName)
                || "com.geely.radio".equals(packageName);
    }

    private static String text(MediaMetadata meta, String key) {
        if (meta == null) return "";
        try {
            CharSequence value = meta.getText(key);
            return value == null ? "" : value.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static Bitmap artwork(MediaMetadata meta, String artUri) {
        if (meta == null) return null;
        Bitmap bitmap = null;
        try {
            bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (bitmap == null) bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (bitmap == null) bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        } catch (Throwable ignored) {
        }
        if (bitmap == null && artUri != null && !artUri.isEmpty()) {
            bitmap = artCache.get(artUri);
            if (bitmap == null) {
                // content:// и file:// читаем сразу; http(s) — в фоне (requestArtwork).
                bitmap = bitmapFromUri(artUri);
                if (bitmap != null) {
                    bitmap = scaleArtwork(bitmap, 256);
                    if (bitmap != null) artCache.put(artUri, bitmap);
                } else {
                    requestArtwork(artUri);
                }
            }
        }
        if (bitmap == null) return null;
        return scaleArtwork(bitmap, 256);
    }

    private static Bitmap scaleArtwork(Bitmap bitmap, int max) {
        if (bitmap == null) return null;
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        if (width <= max && height <= max) return bitmap;
        float scale = Math.min((float) max / width, (float) max / height);
        try {
            return Bitmap.createScaledBitmap(bitmap,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
        } catch (Throwable t) {
            return bitmap;
        }
    }

    /** Асинхронно загружает обложку по ссылке из метаданных сессии. */
    private static void requestArtwork(final String uri) {
        if (uri == null || uri.isEmpty()) return;
        synchronized (ART_LOCK) {
            if (artPending.contains(uri)) return;
            Long tried = artTried.get(uri);
            long now = SystemClock.uptimeMillis();
            if (tried != null && now - tried < ART_RETRY_MS) return;
            artPending.add(uri);
            artTried.put(uri, now);
        }
        artExecutor.execute(() -> {
            Bitmap bmp = null;
            try {
                bmp = loadArtwork(uri);
            } catch (Throwable ignored) {
            }
            synchronized (ART_LOCK) {
                artPending.remove(uri);
            }
            if (bmp == null) return;
            final Bitmap loaded = scaleArtwork(bmp, 256);
            if (loaded == null) return;
            artCache.put(uri, loaded);
            Handler h = handler;
            if (h != null) h.post(() -> applyLoadedArtwork(uri, loaded));
        });
    }

    private static void applyLoadedArtwork(String uri, Bitmap bitmap) {
        if (handler == null || !started) return;
        Snapshot s = snapshot;
        if (s == null || !s.hasSession || !uri.equals(s.artworkUri)) return;
        if (s.artwork != null && s.artwork.sameAs(bitmap)) return;
        snapshot = new Snapshot(s.hasSession, s.title, s.artist, s.album,
                s.packageName, bitmap, s.playing, s.artworkUri);
        notifyChanged(uri);
    }

    private static void notifyChanged(String uri) {
        LogStore.add(appContext, "media artwork loaded " + uri);
        notifyChange();
    }

    private static Bitmap loadArtwork(String value) {
        Context c = appContext;
        if (c == null || value == null || value.isEmpty()) return null;
        HttpURLConnection conn = null;
        try {
            Uri uri = Uri.parse(value);
            String scheme = uri.getScheme();
            InputStream in;
            if (scheme == null || "content".equals(scheme) || "file".equals(scheme)
                    || "android.resource".equals(scheme)) {
                in = c.getContentResolver().openInputStream(uri);
            } else if ("http".equals(scheme) || "https".equals(scheme)) {
                URL url = new URL(value);
                conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(7000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = conn.getResponseCode();
                if (code >= 400) return null;
                in = conn.getInputStream();
            } else {
                return null;
            }
            if (in == null) return null;
            byte[] data;
            try (InputStream stream = in) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = stream.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 4 * 1024 * 1024) return null;
                }
                data = out.toByteArray();
            }
            if (data.length == 0) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > 512) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) {
                try { conn.disconnect(); } catch (Throwable ignored) {}
            }
        }
    }

    private static String uriText(MediaMetadata meta, String key) {
        if (meta == null) return "";
        try {
            String value = meta.getString(key);
            if (value != null && !value.isEmpty()) return value;
        } catch (Throwable ignored) {
        }
        return text(meta, key);
    }

    private static Bitmap bitmapFromUri(String value) {
        Context c = appContext;
        if (c == null || value == null || value.isEmpty()) return null;
        try {
            android.net.Uri uri = android.net.Uri.parse(value);
            String scheme = uri.getScheme();
            if (scheme != null && !"content".equals(scheme) && !"file".equals(scheme)) return null;
            try (java.io.InputStream in = c.getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                android.graphics.BitmapFactory.Options bounds = new android.graphics.BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                android.graphics.BitmapFactory.decodeStream(in, null, bounds);
                int sample = 1;
                int max = Math.max(bounds.outWidth, bounds.outHeight);
                while (max / sample > 512) sample *= 2;
                try (java.io.InputStream second = c.getContentResolver().openInputStream(uri)) {
                    if (second == null) return null;
                    android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                    opts.inSampleSize = sample;
                    return android.graphics.BitmapFactory.decodeStream(second, null, opts);
                }
            }
        } catch (Throwable t) {
            return null;
        }
    }

    private static void sendKey(int keyCode) {
        sendKey(appContext, keyCode);
    }

    private static void sendKey(Context context, int keyCode) {
        Context c = context != null ? context.getApplicationContext() : appContext;
        if (c == null) return;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            long now = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(now, now + 1,
                    KeyEvent.ACTION_UP, keyCode, 0));
            LogStore.add(c, "media key via AudioManager: " + keyCode);
        } catch (Throwable t) {
            LogStore.add(c, "media key failed: " + t);
        }
    }
}
