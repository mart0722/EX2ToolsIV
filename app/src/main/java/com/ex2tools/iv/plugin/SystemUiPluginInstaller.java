package com.ex2tools.iv.plugin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.car.LegacyPluginCleanup;
import com.ex2tools.iv.home.HomeConfig;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Установка/откат патченного штатного SystemUI-плагина через PackageInstaller.
 * Требует uid system и platform-подпись; работает без root remount.
 */
public final class SystemUiPluginInstaller {

    private static final String PKG = SystemUiPluginPatcher.PKG;
    private static final String FALLBACK_FACTORY =
            "/system/app/GeelyAutoSystemUIPlugin/GeelyAutoSystemUIPlugin.apk";
    private static final int MATCH_FACTORY_ONLY = 0x00200000;
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);
    private static final long SAFE_RESTART_DELAY_MS = 45_000L;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final AtomicBoolean RESTART_PENDING = new AtomicBoolean(false);
    private static volatile Context pendingRestartContext;
    private static volatile String pendingRestartReason = "";
    private static final Runnable RESTART_RUNNABLE = new Runnable() {
        @Override
        public void run() {
            RESTART_PENDING.set(false);
            Context app = pendingRestartContext;
            String reason = pendingRestartReason;
            if (app == null) return;
            PluginState state = PluginState.detect(app);
            if (state.isForeign()) {
                LogStore.add(app, "sysui restart skipped (foreign): " + state.describe(app));
                return;
            }
            restartSystemUi(app);
            LogStore.add(app, "sysui plugin: systemui restarted (" + reason + ")");
        }
    };
    private static volatile String lastMessage = "";

    private SystemUiPluginInstaller() {
    }

    public static String lastMessage() {
        return lastMessage;
    }

    public static boolean isNeeded(Context c) {
        return Prefs.statusDate(c) || Prefs.statusDockEnabled(c)
                || Prefs.statusAny(c) || Prefs.hideUsbIcon(c)
                || Prefs.hvacDigital(c) || HomeConfig.navEmbedWanted(c);
    }

    private static boolean hasUpdatedFlag(Context c) {
        try {
            ApplicationInfo info = c.getPackageManager().getApplicationInfo(PKG, 0);
            return (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String markerRevision(Context c) {
        try {
            ApplicationInfo info = c.getPackageManager().getApplicationInfo(PKG, 0);
            return markerRevisionOfFile(new File(info.sourceDir));
        } catch (Throwable t) {
            return null;
        }
    }

    private static String markerRevisionOfFile(File apk) {
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry e = zip.getEntry(SystemUiPluginPatcher.MARKER);
            if (e == null) return null;
            String text;
            try (InputStream in = zip.getInputStream(e)) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    if (n > 0) out.write(buf, 0, n);
                }
                text = out.toString("UTF-8");
            }
            for (String line : text.split("\\r?\\n")) {
                if (line.startsWith("rev=")) return line.substring(4).trim();
            }
            return "";
        } catch (Throwable t) {
            return null;
        }
    }

    /** Запомнить момент пробуждения/загрузки, чтобы не трогать SystemUI в окне SystemUIHeartbeat. */
    public static void noteWake(Context c) {
        try {
            Prefs.setSysuiWakeAt(c.getApplicationContext(), System.currentTimeMillis());
        } catch (Throwable ignored) {
        }
    }

    /** Установлен ли наш runtime-патч актуальной ревизии (без чужого bind/плагина). */
    public static boolean isPatched(Context c) {
        return PluginState.detect(c).kind() == PluginState.Kind.OWN_OK;
    }

    /** Установлено ли любое наше runtime-обновление (маркер есть). */
    public static boolean hasRuntimePatch(Context c) {
        return hasUpdatedFlag(c) && markerRevision(c) != null;
    }

    public static File factoryApk(Context c) {
        try {
            PackageInfo info = c.getPackageManager().getPackageInfo(PKG, MATCH_FACTORY_ONLY);
            if (info != null && info.applicationInfo != null && info.applicationInfo.sourceDir != null) {
                File f = new File(info.applicationInfo.sourceDir);
                if (f.isFile() && f.canRead()) return f;
            }
        } catch (Throwable ignored) {
        }
        File fallback = new File(FALLBACK_FACTORY);
        return fallback.isFile() && fallback.canRead() ? fallback : null;
    }

    public static void ensurePatchedAsync(Context context, String reason) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            boolean ok = ensurePatched(app, reason);
            LogStore.add(app, "sysui plugin ensure (" + reason + "): "
                    + (ok ? "ok" : "failed: " + lastMessage));
        }, "ex2-sysui-patch").start();
    }

    public static void restoreAsync(Context context, String reason) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            if (!isNeeded(app)) {
                boolean ok = restore(app);
                LogStore.add(app, "sysui plugin restore (" + reason + "): "
                        + (ok ? "ok" : "failed"));
            }
        }, "ex2-sysui-restore").start();
    }

    /** Синхронно патчит factory APK и ставит его update'ом. Только фоновый поток. */
    public static boolean ensurePatched(Context c, String reason) {
        PluginState state = PluginState.detect(c);
        if (state.isForeign()) {
            lastMessage = "foreign plugin: " + state.describe(c) + " (" + state.detail() + ")";
            LogStore.add(c, "sysui plugin: refuse (" + reason + "): " + lastMessage);
            return false;
        }
        if (state.kind() == PluginState.Kind.OWN_OK) {
            lastMessage = "already patched";
            return true;
        }
        if (!state.needsInstall()) {
            lastMessage = "plugin state: " + state.kind() + " (" + state.detail() + ")";
            LogStore.add(c, "sysui plugin: cannot patch (" + reason + "): " + lastMessage);
            return false;
        }
        if (!BUSY.compareAndSet(false, true)) {
            lastMessage = "busy";
            return false;
        }
        File out = null;
        try {
            lastMessage = "";
            LogStore.add(c, "sysui plugin: ensure (" + reason + ")");
            // 1) Remove legacy bind-mount fallback; otherwise "factory" APK is our old mount.
            if (!LegacyPluginCleanup.removeBindMounts(c)) {
                lastMessage = "legacy cleanup failed: " + LegacyPluginCleanup.lastMessage();
                return false;
            }
            // If an older runtime revision is installed, remove it so factory becomes readable.
            if (hasRuntimePatch(c) && !isPatched(c)) {
                if (!uninstallUpdate(c)) {
                    lastMessage = "old plugin update uninstall failed";
                    return false;
                }
            }
            PrivateKey key = SystemUiPluginKeys.privateKey(c);
            X509Certificate cert = SystemUiPluginKeys.certificate(c);
            if (!SystemUiPluginKeys.keyMatchesCert(key, cert)) {
                lastMessage = "platform key/cert mismatch";
                return false;
            }
            if (!SystemUiPluginKeys.packageSignedWithCert(c, c.getPackageName(), cert)) {
                lastMessage = "app is not platform-signed by our cert";
                return false;
            }
            // Stock OTA update of the plugin with a foreign signature cannot be updated
            // over; drop it first so factory APK becomes the install base.
            if (hasUpdatedFlag(c) && !SystemUiPluginKeys.packageSignedWithCert(c, PKG, cert)) {
                if (!uninstallUpdate(c)) {
                    lastMessage = "stock plugin update removal failed";
                    return false;
                }
            }
            File factory = factoryApk(c);
            if (factory == null) {
                lastMessage = "factory systemui plugin not found";
                return false;
            }
            if (!SystemUiPluginKeys.archiveSignedWithCert(c, factory.getAbsolutePath(), cert)) {
                lastMessage = "factory plugin is not platform-signed by our cert";
                return false;
            }
            int installedVersion = 0;
            try {
                installedVersion = c.getPackageManager().getPackageInfo(PKG, 0).versionCode;
            } catch (Throwable ignored) {
            }
            PackageInfo factoryInfo = c.getPackageManager()
                    .getPackageArchiveInfo(factory.getAbsolutePath(), 0);
            String version = factoryInfo == null ? "" : String.valueOf(factoryInfo.versionName);
            int factoryVersion = factoryInfo == null ? 0 : factoryInfo.versionCode;
            // versionCode must be strictly higher than whatever is installed now
            // (stock OTA updates may be newer than the factory APK).
            int newVersionCode = Math.max(installedVersion, factoryVersion) + 1;
            byte[] inject = SystemUiPluginPatcher.extractInjectDex(
                    new File(c.getApplicationInfo().sourceDir));
            File tmpDir = new File(c.getCacheDir(), "plugin-patch");
            if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) {
                lastMessage = "cannot create temp dir";
                return false;
            }
            out = new File(tmpDir, "plugin-patched.apk");
            //noinspection ResultOfMethodCallIgnored
            out.delete();
            SystemUiPluginPatcher.patch(factory, inject, version, newVersionCode, key,
                    Collections.singletonList(cert), tmpDir, out);
            installUpdate(c, out);
            String rev = markerRevision(c);
            if (!hasRuntimePatch(c) || !String.valueOf(SystemUiPluginPatcher.PATCH_REV).equals(rev)) {
                lastMessage = "patched plugin verification failed (rev=" + rev + ")";
                return false;
            }
            lastMessage = "patched ok (" + version + ")";
            LogStore.add(c, "sysui plugin: " + lastMessage);
            scheduleSystemUiRestart(c, reason);
            return true;
        } catch (Throwable t) {
            lastMessage = t.getMessage() == null ? t.toString() : t.getMessage();
            LogStore.add(c, "sysui plugin patch failed: " + lastMessage);
            return false;
        } finally {
            if (out != null) {
                //noinspection ResultOfMethodCallIgnored
                out.delete();
            }
            BUSY.set(false);
        }
    }

    public static boolean restore(Context c) {
        // Старый bind-mount vdsafe снимаем по возможности: runtime-откат
        // должен работать и без shell, как у даты/дока.
        LegacyPluginCleanup.removeBindMounts(c);
        PluginState state = PluginState.detect(c);
        if (state.isForeign()) {
            lastMessage = "foreign plugin left intact";
            LogStore.add(c, "sysui plugin: restore skipped, foreign plugin (" + state.describe(c) + ")");
            return true;
        }
        if (!hasRuntimePatch(c)) {
            lastMessage = "restored";
            return true;
        }
        boolean ok = uninstallUpdate(c);
        if (ok) scheduleSystemUiRestart(c, "restore");
        lastMessage = ok ? "restored" : "restore failed";
        return ok;
    }

    /**
     * Перезапуск SystemUI только вне первого окна после пробуждения: вендорский
     * SystemUIHeartbeat ребутит ГУ, если PID SystemUI изменился, пока он бодрствует.
     */
    private static void scheduleSystemUiRestart(Context c, String reason) {
        Context app = c.getApplicationContext();
        long wakeAt = Prefs.sysuiWakeAt(app);
        long sinceWake = wakeAt <= 0 ? Long.MAX_VALUE : System.currentTimeMillis() - wakeAt;
        long delay = SAFE_RESTART_DELAY_MS - sinceWake;
        if (delay <= 0) {
            synchronized (SystemUiPluginInstaller.class) {
                MAIN.removeCallbacks(RESTART_RUNNABLE);
                RESTART_PENDING.set(false);
            }
            restartSystemUi(app);
            LogStore.add(app, "sysui plugin: systemui restarted (" + reason + ")");
            return;
        }
        synchronized (SystemUiPluginInstaller.class) {
            pendingRestartContext = app;
            pendingRestartReason = reason == null ? "" : reason;
            MAIN.removeCallbacks(RESTART_RUNNABLE);
            RESTART_PENDING.set(true);
            MAIN.postDelayed(RESTART_RUNNABLE, delay);
        }
        LogStore.add(app, "sysui plugin: systemui restart deferred " + delay + "ms (" + reason + ")");
    }

    /**
     * PackageInstaller дописывает extras (статус/сообщение) в Intent колбэка,
     * поэтому PendingIntent обязан быть mutable: на API 28 immutable-флаг не даёт
     * системе заполнить extras и колбэк приходит с пустым статусом.
     */
    private static int mutableCallbackFlags() {
        int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            flags |= android.app.PendingIntent.FLAG_MUTABLE;
        }
        return flags;
    }

    private static void installUpdate(Context c, File apk) throws Exception {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setAppPackageName(PKG);
        params.setSize(apk.length());
        int sessionId = pi.createSession(params);
        try {
            try (PackageInstaller.Session session = pi.openSession(sessionId)) {
                try (InputStream in = new FileInputStream(apk);
                     OutputStream out = session.openWrite("base.apk", 0, apk.length())) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) >= 0) {
                        if (n > 0) out.write(buf, 0, n);
                    }
                    session.fsync(out);
                }
                String action = c.getPackageName() + ".PLUGIN_INSTALL_" + System.nanoTime();
                final CountDownLatch latch = new CountDownLatch(1);
                final AtomicInteger status = new AtomicInteger(Integer.MIN_VALUE);
                final AtomicReference<String> message = new AtomicReference<>("");
                BroadcastReceiver receiver = new BroadcastReceiver() {
                    @Override
                    public void onReceive(Context context, Intent intent) {
                        status.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE));
                        message.set(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                        latch.countDown();
                    }
                };
                ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                        ContextCompat.RECEIVER_NOT_EXPORTED);
                try {
                    Intent intent = new Intent(action).setPackage(c.getPackageName());
                    android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(c, sessionId,
                            intent, mutableCallbackFlags());
                    session.commit(pending.getIntentSender());
                    if (!latch.await(180L, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("install timeout");
                    }
                } finally {
                    try {
                        c.unregisterReceiver(receiver);
                    } catch (Throwable ignored) {
                    }
                }
                int st = status.get();
                if (st != PackageInstaller.STATUS_SUCCESS) {
                    throw new IllegalStateException("install status=" + st + " " + message.get());
                }
            }
        } catch (Throwable t) {
            try {
                pi.abandonSession(sessionId);
            } catch (Throwable ignored) {
            }
            throw t;
        }
    }

    private static boolean uninstallUpdate(Context c) {
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            String action = c.getPackageName() + ".PLUGIN_UNINSTALL_" + System.nanoTime();
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicInteger status = new AtomicInteger(Integer.MIN_VALUE);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    status.set(intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Integer.MIN_VALUE));
                    latch.countDown();
                }
            };
            ContextCompat.registerReceiver(c, receiver, new IntentFilter(action),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            try {
                android.app.PendingIntent pending = android.app.PendingIntent.getBroadcast(c, 0,
                        new Intent(action).setPackage(c.getPackageName()),
                        mutableCallbackFlags());
                pi.uninstall(PKG, pending.getIntentSender());
                latch.await(60L, TimeUnit.SECONDS);
            } finally {
                try {
                    c.unregisterReceiver(receiver);
                } catch (Throwable ignored) {
                }
            }
            // Wait until PMS removes FLAG_UPDATED_SYSTEM_APP (or marker disappears).
            long deadline = System.currentTimeMillis() + 15000L;
            while (System.currentTimeMillis() < deadline && hasRuntimePatch(c)) {
                try {
                    Thread.sleep(300L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return !hasRuntimePatch(c);
        } catch (Throwable t) {
            LogStore.add(c, "sysui plugin uninstall error: " + t);
            return false;
        }
    }

    private static void restartSystemUi(Context c) {
        try {
            int uid = c.getPackageManager().getApplicationInfo("com.android.systemui", 0).uid;
            Class<?> amClass = Class.forName("android.app.ActivityManager");
            Object am = amClass.getMethod("getService").invoke(null);
            am.getClass().getMethod("killApplicationProcess", String.class, int.class)
                    .invoke(am, "com.android.systemui", uid);
            LogStore.add(c, "sysui plugin: systemui restarted");
            try {
                Thread.sleep(1500L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } catch (Throwable t) {
            LogStore.add(c, "sysui plugin restart failed: " + t);
        }
    }

    /**
     * Автоматические boot-retry отключены: переустановка плагина и kill SystemUI
     * на пробуждении вызывают ребут ГУ через вендорский SystemUIHeartbeat.
     * Плагин применяется только по явному действию пользователя в настройках.
     */
    public static void scheduleBootRetries(Context context) {
    }
}
