package com.ex2tools.iv.media;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;

import com.ex2tools.iv.LogStore;

import java.util.ArrayList;
import java.util.List;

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

        Snapshot(boolean hasSession, String title, String artist, String album,
                 String packageName, Bitmap artwork, boolean playing) {
            this.hasSession = hasSession;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.album = album == null ? "" : album;
            this.packageName = packageName == null ? "" : packageName;
            this.artwork = artwork;
            this.playing = playing;
        }
    }

    private static final Snapshot EMPTY = new Snapshot(false, "", "", "", "", null, false);
    private static final long REFRESH_MS = 1500L;
    private static final Object LOCK = new Object();
    private static volatile Snapshot snapshot = EMPTY;
    private static MediaSessionManager sessions;
    private static MediaController controller;
    private static Handler handler;
    private static Context appContext;
    private static Runnable onChange;
    private static String lastSessions;
    private static String lastChosen;
    private static boolean started;

    private MediaSessionWatcher() {
    }

    public static void start(Context c, Runnable listener) {
        synchronized (LOCK) {
            onChange = listener;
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

    public static void togglePlayPause() {
        if (isRadioSelected()) {
            Snapshot current = snapshot;
            int key = current != null && current.playing
                    ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY;
            if (EcarxMediaCenterClient.sendMediaKey(key)) return;
        }
        if (isNativeUsbOrDabSelected()) {
            Snapshot current = snapshot;
            int key = current != null && current.playing
                    ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY;
            if (EcarxMediaCenterClient.sendMediaKey(key)) return;
        }
        MediaController c = controller;
        if (c == null) {
            refresh();
            c = controller;
        }
        if (c == null) return;
        try {
            PlaybackState state = c.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_PLAYING) {
                c.getTransportControls().pause();
            } else {
                c.getTransportControls().play();
            }
        } catch (Throwable t) {
            sendKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        }
    }

    public static void next() {
        if (isRadioSelected() || isNativeUsbOrDabSelected()) {
            if (EcarxMediaCenterClient.sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)) return;
        }
        MediaController c = controller;
        if (c == null) {
            refresh();
            c = controller;
        }
        if (c == null) {
            sendKey(KeyEvent.KEYCODE_MEDIA_NEXT);
            return;
        }
        try {
            c.getTransportControls().skipToNext();
        } catch (Throwable t) {
            sendKey(KeyEvent.KEYCODE_MEDIA_NEXT);
        }
    }

    public static void previous() {
        if (isRadioSelected() || isNativeUsbOrDabSelected()) {
            if (EcarxMediaCenterClient.sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)) return;
        }
        MediaController c = controller;
        if (c == null) {
            refresh();
            c = controller;
        }
        if (c == null) {
            sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
            return;
        }
        try {
            c.getTransportControls().skipToPrevious();
        } catch (Throwable t) {
            sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
        }
    }

    private static final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            controllers -> refresh();

    private static final MediaController.Callback controllerCallback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            postUpdate();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            postUpdate();
        }

        @Override
        public void onSessionDestroyed() {
            refresh();
        }
    };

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
            refresh();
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
            setEmpty();
            return;
        }
        if (active == null) active = new ArrayList<>();
        StringBuilder signature = new StringBuilder();
        for (MediaController candidate : active) {
            signature.append(candidate.getPackageName()).append('/')
                    .append(candidate.getTag()).append(':')
                    .append(stateOf(candidate)).append(';');
        }
        if (!signature.toString().equals(lastSessions)) {
            lastSessions = signature.toString();
            LogStore.add(appContext, "media sessions: " + lastSessions);
        }
        MediaController chosen = null;
        if (controller != null && active.contains(controller) && isPlaying(controller)) {
            chosen = controller;
        } else {
            for (MediaController candidate : active) {
                if (isPlaying(candidate)) {
                    chosen = candidate;
                    break;
                }
            }
        }
        if (chosen == null && controller != null && active.contains(controller)) {
            chosen = controller;
        }
        if (chosen == null && !active.isEmpty()) chosen = active.get(0);
        if (chosen != controller) {
            if (controller != null) {
                try {
                    controller.unregisterCallback(controllerCallback);
                } catch (Throwable ignored) {
                }
            }
            controller = chosen;
            if (controller != null) {
                try {
                    controller.registerCallback(controllerCallback, h);
                } catch (Throwable t) {
                    LogStore.add(appContext, "media watcher callback failed: " + t);
                }
            }
        }
        updateSnapshot();
    }

    private static boolean isPlaying(MediaController controller) {
        if (controller == null) return false;
        try {
            PlaybackState state = controller.getPlaybackState();
            return state != null && state.getState() == PlaybackState.STATE_PLAYING;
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
                + "|" + next.playing;
        if (!chosenKey.equals(lastChosen)) {
            lastChosen = chosenKey;
            LogStore.add(appContext, "media chosen=" + next.packageName + " title=" + next.title
                    + " artist=" + next.artist + " playing=" + next.playing);
        }
        Snapshot previous = snapshot;
        if (previous.hasSession == true
                && previous.title.equals(next.title)
                && previous.artist.equals(next.artist)
                && previous.album.equals(next.album)
                && previous.packageName.equals(next.packageName)
                && previous.playing == next.playing) {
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
        Bitmap artwork = artwork(meta);
        boolean playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        String pkg;
        try {
            pkg = c.getPackageName();
        } catch (Throwable t) {
            pkg = "";
        }
        return new Snapshot(true, title, artist, album, pkg, artwork, playing);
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
            if (nativeOk && nativeSnapshot.playing) return nativeSnapshot;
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

    private static Bitmap artwork(MediaMetadata meta) {
        if (meta == null) return null;
        Bitmap bitmap = null;
        try {
            bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (bitmap == null) bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (bitmap == null) bitmap = meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        } catch (Throwable ignored) {
        }
        if (bitmap == null) return null;
        int max = 256;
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

    private static void sendKey(int keyCode) {
        Context c = appContext;
        if (c == null) return;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, keyCode));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, keyCode));
        } catch (Throwable ignored) {
        }
    }
}
