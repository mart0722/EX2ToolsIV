package com.ex2tools.iv.home;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.media.MediaCoverLoader;

import java.util.List;

/**
 * Читает «сейчас играет» из любых активных MediaSession и управляет
 * воспроизведением. Нужно право MEDIA_CONTENT_CONTROL — у системного UID оно
 * есть. Обложка: bitmap / content|file URI / http(s) (Geely Sound и др.).
 */
public final class MusicController {

    public interface Listener {
        void onMusicChanged();
    }

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String preferredPackage;
    private final Listener listener;
    private MediaSessionManager manager;
    private MediaController current;
    private String error = "";
    private boolean started;
    /** URI обложки, для которой уже заказана фоновая загрузка. */
    private String pendingCoverUri = "";
    private Bitmap coverMemory;
    private String coverMemoryUri = "";

    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            controllers -> pick(controllers);

    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override
        public void onMetadataChanged(MediaMetadata metadata) {
            listener.onMusicChanged();
        }

        @Override
        public void onPlaybackStateChanged(PlaybackState state) {
            listener.onMusicChanged();
        }

        @Override
        public void onSessionDestroyed() {
            refresh();
        }
    };

    public MusicController(Context context, String preferredPackage, Listener listener) {
        this.context = context.getApplicationContext();
        this.preferredPackage = preferredPackage;
        this.listener = listener;
    }

    public void start() {
        if (started) return;
        try {
            manager = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            manager.addOnActiveSessionsChangedListener(sessionsListener, (ComponentName) null, main);
            started = true;
            error = "";
            refresh();
        } catch (Throwable t) {
            error = String.valueOf(t);
            LogStore.add(context, "music: sessions unavailable: " + t);
            listener.onMusicChanged();
        }
    }

    public void stop() {
        if (!started) return;
        started = false;
        try {
            manager.removeOnActiveSessionsChangedListener(sessionsListener);
        } catch (Throwable ignored) {
        }
        if (current != null) {
            try {
                current.unregisterCallback(callback);
            } catch (Throwable ignored) {
            }
            current = null;
        }
    }

    public void refresh() {
        if (manager == null) return;
        try {
            pick(manager.getActiveSessions((ComponentName) null));
        } catch (Throwable t) {
            error = String.valueOf(t);
            LogStore.add(context, "music: getActiveSessions failed: " + t);
            listener.onMusicChanged();
        }
    }

    private void pick(List<MediaController> controllers) {
        MediaController best = choose(controllers);
        boolean same = best != null && current != null
                && best.getSessionToken().equals(current.getSessionToken());
        if (!same) {
            if (current != null) {
                try {
                    current.unregisterCallback(callback);
                } catch (Throwable ignored) {
                }
            }
            current = best;
            clearCoverMemory();
            if (current != null) current.registerCallback(callback, main);
        }
        listener.onMusicChanged();
    }

    /**
     * Любое приложение с активной MediaSession: сначала то, что сейчас играет,
     * иначе самая свежая сессия. preferredPackage — только запасной вариант
     * (запуск плеера, когда сессий нет).
     */
    private MediaController choose(List<MediaController> controllers) {
        if (controllers == null || controllers.isEmpty()) return null;
        MediaController playing = null;
        long playingAt = Long.MIN_VALUE;
        MediaController recent = null;
        long recentAt = Long.MIN_VALUE;
        MediaController preferred = null;
        for (MediaController c : controllers) {
            if (c == null) continue;
            String pkg = c.getPackageName();
            if (pkg == null || pkg.equals(context.getPackageName())) continue;
            long at = lastActiveAt(c);
            if (isPlaying(c) && at >= playingAt) {
                playing = c;
                playingAt = at;
            }
            if (at >= recentAt) {
                recent = c;
                recentAt = at;
            }
            if (preferredPackage != null && preferredPackage.equals(pkg)) {
                preferred = c;
            }
        }
        if (playing != null) return playing;
        if (recent != null) return recent;
        return preferred;
    }

    private static boolean isPlaying(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        if (s == null) return false;
        int state = s.getState();
        return state == PlaybackState.STATE_PLAYING
                || state == PlaybackState.STATE_BUFFERING
                || state == PlaybackState.STATE_FAST_FORWARDING
                || state == PlaybackState.STATE_REWINDING
                || state == PlaybackState.STATE_SKIPPING_TO_NEXT
                || state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS;
    }

    private static long lastActiveAt(MediaController controller) {
        PlaybackState state = controller.getPlaybackState();
        return state == null ? 0L : state.getLastPositionUpdateTime();
    }

    public boolean hasSession() {
        return current != null;
    }

    public String error() {
        return error;
    }

    public String packageName() {
        if (current != null) {
            String pkg = current.getPackageName();
            if (pkg != null && !pkg.isEmpty()) return pkg;
        }
        return preferredPackage == null ? "" : preferredPackage;
    }

    public String title() {
        MediaMetadata m = metadata();
        if (m == null) return "";
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (t == null) t = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return t == null ? "" : t;
    }

    public String artist() {
        MediaMetadata m = metadata();
        if (m == null) return "";
        String a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (a == null) a = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        if (a == null) a = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        return a == null ? "" : a;
    }

    /** Отпечаток обложки для UI: меняется, когда URI или кэш стали доступны. */
    public String coverFingerprint() {
        MediaMetadata m = metadata();
        if (m == null) return "";
        String uri = MediaCoverLoader.artUri(m);
        boolean ready = cover() != null;
        return uri + "\u0000" + (ready ? "1" : "0");
    }

    public Bitmap cover() {
        MediaMetadata m = metadata();
        if (m == null) {
            clearCoverMemory();
            return null;
        }
        String uri = MediaCoverLoader.artUri(m);
        if (!uri.isEmpty() && uri.equals(coverMemoryUri) && coverMemory != null
                && !coverMemory.isRecycled()) {
            return coverMemory;
        }
        Bitmap decoded = MediaCoverLoader.decodeCached(context, m);
        if (decoded != null) {
            coverMemory = decoded;
            coverMemoryUri = uri;
            pendingCoverUri = "";
            return decoded;
        }
        if (!uri.isEmpty()) {
            String scheme = Uri.parse(uri).getScheme();
            if (("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))
                    && !uri.equals(pendingCoverUri)) {
                pendingCoverUri = uri;
                final String want = uri;
                MediaCoverLoader.prefetch(context, m, bitmap -> {
                    if (bitmap == null || !want.equals(MediaCoverLoader.artUri(metadata()))) {
                        return;
                    }
                    coverMemory = bitmap;
                    coverMemoryUri = want;
                    pendingCoverUri = "";
                    listener.onMusicChanged();
                });
            }
        }
        return null;
    }

    private void clearCoverMemory() {
        coverMemory = null;
        coverMemoryUri = "";
        pendingCoverUri = "";
    }

    public boolean playing() {
        return current != null && isPlaying(current);
    }

    /** Доля проигранного трека 0..1 или -1, если длительность неизвестна. */
    public float progress() {
        MediaMetadata m = metadata();
        PlaybackState s = current == null ? null : current.getPlaybackState();
        if (m == null || s == null) return -1f;
        long duration = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        if (duration <= 0) return -1f;
        long position = s.getPosition();
        if (s.getState() == PlaybackState.STATE_PLAYING) {
            long elapsed = SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime();
            position += (long) (elapsed * s.getPlaybackSpeed());
        }
        return Math.max(0f, Math.min(1f, position / (float) duration));
    }

    private MediaMetadata metadata() {
        return current == null ? null : current.getMetadata();
    }

    public void playPause() {
        if (current == null) return;
        if (playing()) current.getTransportControls().pause();
        else current.getTransportControls().play();
    }

    public void next() {
        if (current != null) current.getTransportControls().skipToNext();
    }

    public void previous() {
        if (current != null) current.getTransportControls().skipToPrevious();
    }

    // ---- Лайк --------------------------------------------------------------------------------

    /** Локальная отметка лайка, когда плеер не сообщает состояние; сбрасывается со сменой трека. */
    private String likeKey = "";
    private boolean likeLocal;
    private String loggedActions = "";

    /** Есть ли активная сессия, у которой можно попробовать поставить лайк. */
    public boolean likeAvailable() {
        return current != null;
    }

    /** Кастомное действие сессии, похожее на «лайк», либо null. */
    private PlaybackState.CustomAction likeAction() {
        PlaybackState s = current == null ? null : current.getPlaybackState();
        if (s == null || s.getCustomActions() == null) return null;
        StringBuilder all = new StringBuilder();
        PlaybackState.CustomAction best = null;
        for (PlaybackState.CustomAction a : s.getCustomActions()) {
            String id = String.valueOf(a.getAction()).toLowerCase(java.util.Locale.ROOT);
            String name = String.valueOf(a.getName()).toLowerCase(java.util.Locale.ROOT);
            all.append(id).append('/').append(name).append("; ");
            String text = id + " " + name;
            boolean dislike = text.contains("dislike") || text.contains("дизлайк")
                    || text.contains("не нравится");
            boolean like = text.contains("like") || text.contains("лайк") || text.contains("нрав")
                    || text.contains("favorite") || text.contains("favourite")
                    || text.contains("избран") || text.contains("heart");
            if (like && !dislike && best == null) best = a;
        }
        String shown = all.toString();
        if (!shown.equals(loggedActions)) {
            loggedActions = shown;
            LogStore.add(context, "music: custom actions of " + current.getPackageName()
                    + ": " + (shown.isEmpty() ? "none" : shown));
        }
        return best;
    }

    private void syncLikeKey() {
        String key = title() + "\u0000" + artist();
        if (!key.equals(likeKey)) {
            likeKey = key;
            likeLocal = false;
        }
    }

    /** Трек уже в «Мне нравится» (по рейтингу сессии, по названию действия либо по нашей отметке). */
    public boolean liked() {
        if (current == null) return false;
        MediaMetadata m = metadata();
        if (m != null) {
            try {
                android.media.Rating r = m.getRating(MediaMetadata.METADATA_KEY_USER_RATING);
                if (r != null && r.isRated()) {
                    if (r.getRatingStyle() == android.media.Rating.RATING_HEART) return r.hasHeart();
                    if (r.getRatingStyle() == android.media.Rating.RATING_THUMB_UP_DOWN) {
                        return r.isThumbUp();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        PlaybackState.CustomAction a = likeAction();
        if (a != null) {
            String text = (a.getAction() + " " + a.getName()).toLowerCase(java.util.Locale.ROOT);
            if (text.contains("unlike") || text.contains("remove") || text.contains("liked")
                    || text.contains("убрать") || text.contains("удал")) {
                return true;
            }
        }
        syncLikeKey();
        return likeLocal;
    }

    /**
     * Ставит или снимает лайк. Возвращает false, если плеер не даёт такой возможности
     * через медиасессию.
     */
    public boolean toggleLike() {
        if (current == null) return false;
        boolean now = liked();
        PlaybackState.CustomAction a = likeAction();
        if (a != null) {
            current.getTransportControls().sendCustomAction(a, null);
        } else {
            MediaMetadata m = metadata();
            android.media.Rating r = m == null ? null
                    : m.getRating(MediaMetadata.METADATA_KEY_USER_RATING);
            if (r == null) return false;
            android.media.Rating next;
            if (r.getRatingStyle() == android.media.Rating.RATING_HEART) {
                next = android.media.Rating.newHeartRating(!now);
            } else if (r.getRatingStyle() == android.media.Rating.RATING_THUMB_UP_DOWN) {
                next = android.media.Rating.newThumbRating(!now);
            } else {
                return false;
            }
            current.getTransportControls().setRating(next);
        }
        syncLikeKey();
        likeLocal = !now;
        return true;
    }
}
