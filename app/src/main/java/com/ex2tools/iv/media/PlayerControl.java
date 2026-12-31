package com.ex2tools.iv.media;

import android.content.Context;
import android.media.AudioManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.view.KeyEvent;

import com.ex2tools.iv.LogStore;

import java.util.List;

/** Пауза воспроизведения у любого плеера, который сейчас играет. */
public final class PlayerControl {
    private PlayerControl() {
    }

    /** Звонки и сам медиацентр машины паузой не трогаем. */
    private static boolean skip(String pkg) {
        return pkg == null
                || "com.android.server.telecom".equals(pkg)
                || "com.android.bluetooth".equals(pkg);
    }

    private static List<MediaController> sessions(Context c) {
        try {
            MediaSessionManager m = (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            return m == null ? null : m.getActiveSessions(null);
        } catch (Throwable t) {
            LogStore.add(c, "player control: sessions " + t);
            return null;
        }
    }

    public static boolean isPlaying(Context c) {
        List<MediaController> list = sessions(c);
        if (list == null) return false;
        for (MediaController s : list) {
            PlaybackState st = s.getPlaybackState();
            if (!skip(s.getPackageName()) && st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                return true;
            }
        }
        return false;
    }

    /** @return true, если хотя бы один играющий плеер получил команду паузы */
    public static boolean pausePlaying(Context c) {
        boolean any = false;
        List<MediaController> list = sessions(c);
        if (list != null) {
            for (MediaController s : list) {
                PlaybackState st = s.getPlaybackState();
                if (skip(s.getPackageName()) || st == null
                        || st.getState() != PlaybackState.STATE_PLAYING) continue;
                try {
                    s.getTransportControls().pause();
                    any = true;
                } catch (Throwable t) {
                    LogStore.add(c, "player control: pause " + s.getPackageName() + " " + t);
                }
            }
        }
        return any;
    }

    /** Запасной путь: медиакнопка «пауза» через AudioManager. */
    public static void pauseKey(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE));
            am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE));
        } catch (Throwable t) {
            LogStore.add(c, "player control: pause key " + t);
        }
    }
}
