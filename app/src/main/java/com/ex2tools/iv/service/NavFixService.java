package com.ex2tools.iv.service;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.Process;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;

import java.io.FileInputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;

/**
 * Opt-in workaround for the ECARX kernel memory guard.
 *
 * <p>The guard thread {@code ecarx_mem_check} kills any process whose RSS
 * exceeds roughly 200 MB. It exits permanently as soon as it sees a process
 * whose task name is {@code recovery}. This service lives in its own
 * {@code :navfix} process and renames its main thread to {@code recovery},
 * so the guard stops checking after the next scan.</p>
 *
 * <p>No root access and no writes to {@code /system}. Disabling stops this
 * process, but the guard only starts again after the head unit is rebooted.</p>
 */
public final class NavFixService extends Service {

    public static final String ACTION_STOP = "com.ex2tools.iv.navfix.STOP";
    private static final String RECOVERY = "recovery";

    public static void start(Context c) {
        try {
            ContextCompat.startForegroundService(c, new Intent(c, NavFixService.class));
        } catch (Throwable t) {
            LogStore.add(c, "navfix start failed: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.startService(new Intent(c, NavFixService.class).setAction(ACTION_STOP));
        } catch (Throwable t) {
            // Fallback: stop the service; the process may linger but will not
            // be started again after a reboot because the preference is off.
            try {
                c.stopService(new Intent(c, NavFixService.class));
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(NotificationHelper.ID_NAVFIX, NotificationHelper.navFix(this));
        if (Prefs.navFix(this)) applyRecoveryName();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action) || !Prefs.navFix(this)) {
            stopForeground(true);
            stopSelf();
            Process.killProcess(Process.myPid());
            return START_NOT_STICKY;
        }
        applyRecoveryName();
        return START_STICKY;
    }

    private void applyRecoveryName() {
        if (RECOVERY.equals(readComm())) return;

        boolean written = writeComm(RECOVERY);
        if (!written) written = setArgV0(RECOVERY);

        String result = readComm();
        boolean applied = RECOVERY.equals(result);
        LogStore.add(this, "navfix apply: comm=" + result
                + (applied ? "" : " (rename failed)"));
    }

    private static String readComm() {
        try (FileInputStream in = new FileInputStream(
                "/proc/self/task/" + Process.myPid() + "/comm")) {
            byte[] buffer = new byte[64];
            int length = in.read(buffer);
            if (length <= 0) return "";
            return new String(buffer, 0, length, StandardCharsets.US_ASCII).trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static boolean writeComm(String name) {
        try (FileChannel channel = FileChannel.open(
                Paths.get("/proc/self/task/" + Process.myPid() + "/comm"),
                StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.wrap(name.getBytes(StandardCharsets.US_ASCII)));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean setArgV0(String name) {
        try {
            Method method = Process.class.getMethod("setArgV0", String.class);
            method.invoke(null, name);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
