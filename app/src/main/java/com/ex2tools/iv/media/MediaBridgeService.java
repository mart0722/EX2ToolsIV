package com.ex2tools.iv.media;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.KeyEvent;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Mirrors the playing third-party MediaSession into Ecarx MediaCenter.
 *
 * MediaCenter then shows title/artist/artwork in the cluster/lower panel and
 * routes steering-wheel media buttons into MusicClientBinder.
 */
public final class MediaBridgeService extends Service {

    private static final String CHANNEL = "media_bridge";
    private static final int NOTIFICATION_ID = 25051;
    private static final long POLL_MS = 1500L;
    private static final long PROGRESS_MS = 1000L;
    private static final long STICKY_MS = 60_000L;

    private static final Set<String> IGNORED = new HashSet<>();
    private static final Set<String> PROJECTION = new HashSet<>();

    static {
        IGNORED.add("ecarx.xsf.mediacenter");
        IGNORED.add("com.android.bluetooth");
        IGNORED.add("com.android.server.telecom");
        IGNORED.add("com.flyme.auto.localmusic.radio");
        IGNORED.add("com.flyme.auto.localmusic.usb");
        IGNORED.add("com.flyme.auto.localmusic.bluetooth");
        IGNORED.add("com.njda.aauto");
        IGNORED.add("com.njda.carplay");
        IGNORED.add("com.google.android.projection.gearhead");

        PROJECTION.add("com.njda.aauto");
        PROJECTION.add("com.njda.carplay");
        PROJECTION.add("com.google.android.projection.gearhead");
    }

    private final Handler main = new Handler(android.os.Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler worker;
    private MediaCenterSvc center;
    private MediaSessionManager sessions;
    private volatile MediaController controller;
    private volatile PlaybackInfoBinder info;
    private MusicClientBinder client;
    private volatile boolean registered;
    private volatile boolean suspended;
    private volatile boolean released;
    private String lastFingerprint = "";
    private long lastPushAt;
    private long lastProgressAt;
    private long controllerAt;
    private boolean sessionsDenied;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            if (!Prefs.mediaBridge(MediaBridgeService.this)) {
                stopSelf();
                return;
            }
            worker.post(MediaBridgeService.this::refresh);
            main.postDelayed(this, POLL_MS);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            list -> worker.post(this::refresh);

    private final MusicClientBinder.Listener musicListener = new MusicClientBinder.Listener() {
        @Override
        public void onPlay() {
            worker.post(() -> transport(PlaybackState.STATE_PLAYING));
        }

        @Override
        public void onPause() {
            worker.post(() -> transport(PlaybackState.STATE_PAUSED));
        }

        @Override
        public void onNext() {
            worker.post(() -> {
                MediaController c = controller;
                if (c == null) return;
                try {
                    c.getTransportControls().skipToNext();
                } catch (Throwable t) {
                    sendKey(KeyEvent.KEYCODE_MEDIA_NEXT);
                }
            });
        }

        @Override
        public void onPrevious() {
            worker.post(() -> {
                MediaController c = controller;
                if (c == null) return;
                try {
                    c.getTransportControls().skipToPrevious();
                } catch (Throwable t) {
                    sendKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
                }
            });
        }

        @Override
        public void onForward(boolean forward) {
            worker.post(() -> seek(forward ? 10_000L : -10_000L));
        }

        @Override
        public void onRewind(boolean rewind) {
            worker.post(() -> seek(rewind ? -10_000L : 10_000L));
        }

        @Override
        public void onExit() {
            worker.post(() -> {
                MediaController c = controller;
                if (c == null) return;
                try {
                    c.getTransportControls().pause();
                } catch (Throwable t) {
                    sendKey(KeyEvent.KEYCODE_MEDIA_PAUSE);
                }
            });
        }

        @Override
        public long position() {
            return currentPosition();
        }

        @Override
        public PlaybackInfoBinder info() {
            PlaybackInfoBinder current = info;
            if (current != null) return current;
            PlaybackInfoBinder idle = new PlaybackInfoBinder(getPackageName());
            idle.setTitle("—");
            idle.setArtist("");
            idle.setAppName("EX2ToolsIV");
            idle.setUuid("idle");
            return idle;
        }
    };

    public static void sync(Context context) {
        Intent intent = new Intent(context, MediaBridgeService.class);
        if (Prefs.mediaBridge(context)) {
            try {
                context.startForegroundService(intent);
            } catch (Throwable t) {
                LogStore.add(context, "media bridge start failed: " + t);
            }
        } else {
            try {
                context.stopService(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("media-bridge");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        sessions = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        center = new MediaCenterSvc(this);
        startForegroundNotification();
        center.connect(this::onCenterReady);
        if (sessions != null) {
            try {
                sessions.addOnActiveSessionsChangedListener(sessionsListener, null);
            } catch (Throwable t) {
                LogStore.add(this, "media bridge sessions listener: " + t);
            }
        }
        main.postDelayed(poll, 1000L);
        worker.post(this::registerMusic);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Prefs.mediaBridge(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        released = true;
        main.removeCallbacks(poll);
        if (sessions != null) {
            try {
                sessions.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (Throwable ignored) {
            }
        }
        if (center != null) center.release();
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    private void startForegroundNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    getString(R.string.media_bridge_title), NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            nm.createNotificationChannel(channel);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, com.ex2tools.iv.MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_apps)
                .setContentTitle(getString(R.string.media_bridge_title))
                .setContentText(getString(R.string.media_bridge_running))
                .setContentIntent(open)
                .setOngoing(true);
        startForeground(NOTIFICATION_ID, builder.build());
    }

    private void onCenterReady(boolean ok, String detail) {
        LogStore.add(this, "media bridge center ready=" + ok + " (" + detail + ")");
        if (ok) {
            worker.post(this::registerMusic);
        } else if (!released) {
            main.postDelayed(() -> {
                if (!released && center != null) center.connect(this::onCenterReady);
            }, 10_000L);
        }
    }

    private void registerMusic() {
        if (center == null || !center.isReady() || center.isRegistered()) return;
        try {
            if (client == null) client = new MusicClientBinder(musicListener);
            if (center.registerMusic(client)) {
                registered = true;
                suspended = false;
                center.updateMediaSourceTypeList(new int[]{6});
                center.declareMediaCenterCapability(new int[]{0, 2, 3});
                center.declareSupportCollectTypes(new int[]{0, 3, 4});
                lastFingerprint = "";
                LogStore.add(this, "media bridge registered");
            }
        } catch (Throwable t) {
            registered = false;
            LogStore.add(this, "media bridge register failed: " + t);
        }
    }

    private void refresh() {
        if (center == null || !center.isReady()) return;
        if (suspended) {
            if (!projectionPlaying()) {
                registerMusic();
            }
        }
        if (!registered || suspended) return;

        boolean projection = projectionPlaying();
        if (projection) {
            try {
                center.unregister();
            } catch (Throwable ignored) {
            }
            registered = false;
            suspended = true;
            controller = null;
            lastFingerprint = "";
            LogStore.add(this, "media bridge: projection active, suspended");
            return;
        }

        List<MediaController> active = activeSessions();
        MediaController chosen = choose(active);
        if (chosen == null) {
            pushIdle();
            return;
        }
        controller = chosen;
        controllerAt = SystemClock.elapsedRealtime();
        PlaybackState state = chosen.getPlaybackState();
        MediaMetadata meta = chosen.getMetadata();
        int status = isPlaying(state) ? 1 : 0;
        long position = currentPosition(state);
        long duration = meta == null ? 0L : meta.getLong(MediaMetadata.METADATA_KEY_DURATION);
        String pkg = safe(chosen.getPackageName());
        String title = meta == null ? "" : text(meta, MediaMetadata.METADATA_KEY_TITLE);
        String artist = meta == null ? "" : text(meta, MediaMetadata.METADATA_KEY_ARTIST);
        if (artist.isEmpty() && meta != null) {
            artist = text(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        String album = meta == null ? "" : text(meta, MediaMetadata.METADATA_KEY_ALBUM);
        String artKey = pkg + "|" + title + "|" + artist + "|" + album;
        Uri artwork = MediaArtwork.save(this, meta, artKey);

        PlaybackInfoBinder current = new PlaybackInfoBinder(getPackageName());
        current.setTitle(title.isEmpty() ? "—" : title);
        current.setArtist(artist);
        current.setAlbum(album);
        current.setDuration(duration);
        current.setStatus(status);
        current.setArtwork(artwork);
        current.setAppName(appLabel(pkg));
        current.setAppIcon(appIcon(pkg));
        current.setUuid(UUID.nameUUIDFromBytes(artKey.getBytes()).toString());
        info = current;

        String fingerprint = pkg + "|" + title + "|" + artist + "|" + status
                + "|" + String.valueOf(artwork);
        long now = SystemClock.elapsedRealtime();
        boolean same = fingerprint.equals(lastFingerprint);
        if (same && status == 1 && now - lastProgressAt >= PROGRESS_MS) {
            lastProgressAt = now;
            try {
                center.updateCurrentProgress(position);
            } catch (Throwable ignored) {
            }
            return;
        }
        if (same && now - lastPushAt < 4000L) return;

        try {
            center.updateCurrentSourceType(6);
            center.updateMusicPlaybackState(current);
            center.updateCurrentProgress(position);
            lastFingerprint = fingerprint;
            lastPushAt = now;
            lastProgressAt = now;
            String focus = center.queryCurrentFocusClient();
            if (status == 1 && !getPackageName().equals(focus) && !protectedFocus(focus)) {
                center.requestPlay();
            }
            LogStore.add(this, "media bridge push " + pkg + " [" + title + " / "
                    + artist + "] status=" + status + " focus=" + focus);
        } catch (Throwable t) {
            registered = false;
            LogStore.add(this, "media bridge push failed: " + t);
        }
    }

    private void pushIdle() {
        // Do not take the panel over before a third-party track has played.
        if (lastFingerprint.isEmpty() || "idle".equals(lastFingerprint)) return;
        PlaybackInfoBinder idle = new PlaybackInfoBinder(getPackageName());
        idle.setTitle("—");
        idle.setArtist("");
        idle.setAppName("EX2ToolsIV");
        idle.setUuid("idle");
        idle.setStatus(0);
        info = idle;
        try {
            center.updateMusicPlaybackState(idle);
            center.updateCurrentProgress(0L);
            lastFingerprint = "idle";
            lastPushAt = SystemClock.elapsedRealtime();
        } catch (Throwable ignored) {
        }
    }

    private List<MediaController> activeSessions() {
        if (sessions == null) return new ArrayList<>();
        try {
            List<MediaController> list = sessions.getActiveSessions(null);
            return list == null ? new ArrayList<>() : list;
        } catch (SecurityException e) {
            if (!sessionsDenied) {
                sessionsDenied = true;
                LogStore.add(this, "media bridge: no MEDIA_CONTENT_CONTROL (" + e + ")");
            }
            return new ArrayList<>();
        } catch (Throwable t) {
            return new ArrayList<>();
        }
    }

    private boolean projectionPlaying() {
        for (MediaController c : activeSessions()) {
            if (c == null || !PROJECTION.contains(c.getPackageName())) continue;
            if (isPlaying(c.getPlaybackState())) return true;
        }
        return false;
    }

    private MediaController choose(List<MediaController> list) {
        MediaController best = null;
        long bestAt = 0L;
        for (MediaController c : list) {
            if (c == null) continue;
            String pkg = c.getPackageName();
            if (pkg == null || pkg.equals(getPackageName()) || IGNORED.contains(pkg)) continue;
            if (!isPlaying(c.getPlaybackState())) continue;
            long at = lastActiveAt(c);
            if (best == null || at > bestAt) {
                best = c;
                bestAt = at;
            }
        }
        if (best != null) return best;
        MediaController last = controller;
        if (last != null && list.contains(last)
                && SystemClock.elapsedRealtime() - controllerAt < STICKY_MS) {
            return last;
        }
        return null;
    }

    /** Never take media focus away from navigation or projection. */
    private static boolean protectedFocus(String focus) {
        if (focus == null) return false;
        String value = focus.toLowerCase();
        return value.contains("navi") || value.contains("maps")
                || value.contains("com.njda.aauto")
                || value.contains("com.njda.carplay")
                || value.contains("projection.gearhead")
                || value.contains("ecarx.xsf.mediacenter");
    }

    private static boolean isPlaying(PlaybackState state) {
        if (state == null) return false;
        int s = state.getState();
        return s == PlaybackState.STATE_PLAYING || s == PlaybackState.STATE_BUFFERING;
    }

    private static long lastActiveAt(MediaController controller) {
        PlaybackState state = controller.getPlaybackState();
        return state == null ? 0L : state.getLastPositionUpdateTime();
    }

    private long currentPosition() {
        return currentPosition(controller == null ? null : controller.getPlaybackState());
    }

    private static long currentPosition(PlaybackState state) {
        if (state == null) return 0L;
        long position = Math.max(0L, state.getPosition());
        if (state.getState() == PlaybackState.STATE_PLAYING) {
            long elapsed = SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime();
            position += (long) (Math.max(0f, state.getPlaybackSpeed()) * Math.max(0L, elapsed));
        }
        return position;
    }

    private void transport(int state) {
        MediaController c = controller;
        if (c == null) {
            refresh();
            c = controller;
            if (c == null) return;
        }
        String pkg = c.getPackageName();
        if (PROJECTION.contains(pkg)) {
            sendKey(state == PlaybackState.STATE_PLAYING
                    ? KeyEvent.KEYCODE_MEDIA_PLAY : KeyEvent.KEYCODE_MEDIA_PAUSE);
            return;
        }
        try {
            if (state == PlaybackState.STATE_PLAYING) {
                c.getTransportControls().play();
            } else {
                c.getTransportControls().pause();
            }
        } catch (Throwable t) {
            sendKey(state == PlaybackState.STATE_PLAYING
                    ? KeyEvent.KEYCODE_MEDIA_PLAY : KeyEvent.KEYCODE_MEDIA_PAUSE);
        }
    }

    private void seek(long delta) {
        MediaController c = controller;
        if (c == null) return;
        long target = Math.max(0L, currentPosition() + delta);
        try {
            c.getTransportControls().seekTo(target);
        } catch (Throwable ignored) {
        }
    }

    private void sendKey(int keyCode) {
        MediaController c = controller;
        if (c == null) return;
        long now = SystemClock.uptimeMillis();
        try {
            c.dispatchMediaButtonEvent(new KeyEvent(now, now,
                    KeyEvent.ACTION_DOWN, keyCode, 0));
            c.dispatchMediaButtonEvent(new KeyEvent(now, now + 1,
                    KeyEvent.ACTION_UP, keyCode, 0));
        } catch (Throwable ignored) {
        }
    }

    private String appLabel(String pkg) {
        if (pkg.isEmpty()) return "Music";
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            return pm.getApplicationLabel(ai).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }

    private String appIcon(String pkg) {
        if (pkg.isEmpty()) return null;
        try {
            ApplicationInfo ai = getPackageManager().getApplicationInfo(pkg, 0);
            if (ai.icon == 0) return null;
            return "android.resource://" + pkg + "/" + ai.icon;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String text(MediaMetadata meta, String key) {
        CharSequence value = meta.getText(key);
        return value == null ? "" : value.toString();
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
