package com.ex2tools.iv.media;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.App;
import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

/**
 * Фоновые фичи вокруг медиа, кроме самого моста MediaCenter:
 * пауза при открытии двери водителя.
 * Зеркалирование в MediaCenter делает {@link MediaBridgeService}.
 */
public final class MediaControlService extends Service {
    private static final int NOTIFICATION_ID = com.ex2tools.iv.NotificationHelper.ID_MEDIA_CONTROL;

    private DoorPauseWatcher door;

    public static boolean anyEnabled(Context c) {
        return Prefs.pauseOnDriverDoor(c);
    }

    /** Запускает сервис или останавливает его в соответствии с настройками. */
    public static void sync(Context c) {
        MediaBridgeService.sync(c);
        Intent i = new Intent(c, MediaControlService.class);
        if (anyEnabled(c)) {
            try {
                ContextCompat.startForegroundService(c, i);
            } catch (Throwable t) {
                LogStore.add(c, "media control start: " + t);
            }
        } else {
            c.stopService(i);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        startForeground(NOTIFICATION_ID, new NotificationCompat.Builder(this, App.CH_SERVICE)
                .setSmallIcon(R.drawable.ic_voice)
                .setContentTitle(getString(R.string.media_control_title))
                .setContentText(getString(R.string.media_control_hint))
                .setOngoing(true).build());
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!anyEnabled(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (Prefs.pauseOnDriverDoor(this)) {
            if (door == null) door = new DoorPauseWatcher(this);
            door.start();
        } else if (door != null) {
            door.stop();
            door = null;
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        if (door != null) door.stop();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
