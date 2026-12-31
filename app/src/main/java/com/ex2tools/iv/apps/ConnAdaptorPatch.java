package com.ex2tools.iv.apps;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Environment;

import com.ex2tools.iv.LogStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Совместимость со старым APK-патчем ConnAdaptor.
 *
 * <p>Гитхаб прячет тост «подключите телефон» через {@code MicToastSuppressor}
 * и не трогает {@code com.njda.adapter}. Если на ГУ ещё стоит наш silence-APK
 * версии 20260227, этот класс возвращает штатный адаптер из бэкапа или
 * вшитого оригинала. Новый патч больше не ставится.
 */
public final class ConnAdaptorPatch {
    public static final String PACKAGE = "com.njda.adapter";
    static final String RESTORE = "connadaptor_patch_restore";

    private static final String ASSET_DIR = "connadaptor";
    private static final String BACKUP_DIR = "EX2ToolsIV/connadaptor";
    private static final String BACKUP_PREFIX = "ConnAdaptor-original-";
    private static final AtomicBoolean RESTORING = new AtomicBoolean(false);

    private static final long VERSION = 20260227L;
    private static final String ORIGINAL_ASSET =
            "ConnAdaptor-20260227-221fe350-original.apk";
    private static final String ORIGINAL_HASH =
            "221FE350D2A7F2D839FA4B3A2592B0FDA5BB102DBB872394801DCFB4A43FA33D";
    private static final String PATCH_HASH =
            "08D1E8E1FD3E795E6B98951ADB82878F6CCD51D007C022828FBEF692C421E2C3";

    private ConnAdaptorPatch() {
    }

    public static void restoreLegacyIfNeeded(Context context) {
        Context app = context.getApplicationContext();
        if (!RESTORING.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                if (!isLegacyPatched(app)) return;
                restore(app);
                LogStore.add(app, "connadaptor: restored stock adapter for GitHub mic toast");
            } catch (Throwable t) {
                LogStore.add(app, "connadaptor restore failed: " + t);
            } finally {
                RESTORING.set(false);
            }
        }, "connadaptor-restore").start();
    }

    static boolean isLegacyPatched(Context context) {
        try {
            Installed installed = findInstalled(context);
            if (installed == null || installed.version != VERSION) return false;
            return PATCH_HASH.equalsIgnoreCase(sha256(installed.apk));
        } catch (Throwable t) {
            return false;
        }
    }

    public static synchronized void restore(Context context) throws Exception {
        if (hasPendingInstall(context)) {
            throw new IOException("ConnAdaptor install already pending");
        }
        Installed installed = findInstalled(context);
        if (installed == null) throw new IOException("ConnAdaptor APK unavailable");
        String currentHash = sha256(installed.apk);
        if (!PATCH_HASH.equalsIgnoreCase(currentHash) || installed.version != VERSION) {
            throw new IOException("Installed ConnAdaptor is not the legacy patch");
        }

        File replacement = resolveBackup();
        boolean temporary = false;
        if (replacement == null && hasAsset(context, ORIGINAL_ASSET)) {
            replacement = File.createTempFile("connadaptor-original-", ".apk",
                    context.getCacheDir());
            temporary = true;
            copyAsset(context, ORIGINAL_ASSET, replacement);
        }
        if (replacement == null) {
            throw new IOException("Original ConnAdaptor backup is missing");
        }
        if (!ORIGINAL_HASH.equalsIgnoreCase(sha256(replacement))) {
            if (temporary) replacement.delete();
            throw new IOException("Unexpected original APK checksum");
        }

        try {
            ApkInfo info = AppsRepository.inspect(context, replacement);
            boolean exactVersion = info.versionCode == VERSION
                    && info.installed && info.installedVersionCode == VERSION;
            boolean knownSigner = validSigner(info.signer) && validSigner(info.installedSigner)
                    && info.signer.equals(info.installedSigner);
            if (!PACKAGE.equals(info.packageName) || !knownSigner || !exactVersion) {
                throw new IOException("Unexpected ConnAdaptor package, version or certificate");
            }
            Installed current = findInstalled(context);
            if (current == null || !installed.apk.equals(current.apk)
                    || !currentHash.equalsIgnoreCase(sha256(current.apk))) {
                throw new IOException("The ConnAdaptor APK changed while preparing installation");
            }
            AppsRepository.install(context, replacement, info, RESTORE, false);
        } finally {
            if (temporary) replacement.delete();
        }
    }

    private static boolean validSigner(String signer) {
        return signer != null && !signer.isEmpty() && !"—".equals(signer);
    }

    private static boolean hasPendingInstall(Context context) {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo session : installer.getMySessions()) {
            if (PACKAGE.equals(session.getAppPackageName())
                    && (session.isActive() || session.isSealed())) {
                return true;
            }
        }
        return false;
    }

    private static Installed findInstalled(Context context)
            throws PackageManager.NameNotFoundException {
        PackageInfo info = context.getPackageManager().getPackageInfo(PACKAGE, 0);
        ApplicationInfo app = info.applicationInfo;
        if (app == null || app.sourceDir == null
                || (app.splitSourceDirs != null && app.splitSourceDirs.length > 0)) {
            return null;
        }
        return new Installed(info.getLongVersionCode(), new File(app.sourceDir));
    }

    private static File resolveBackup() throws IOException {
        File pub = new File(new File(Environment.getExternalStorageDirectory(), BACKUP_DIR),
                BACKUP_PREFIX + VERSION + "-"
                        + ORIGINAL_HASH.substring(0, 8).toLowerCase(Locale.ROOT) + ".apk");
        if (pub.isFile() && ORIGINAL_HASH.equalsIgnoreCase(sha256(pub))) return pub;
        return null;
    }

    private static boolean hasAsset(Context context, String name) {
        try (InputStream ignored = openAsset(context, name)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private static InputStream openAsset(Context context, String name) throws IOException {
        return context.getAssets().open(ASSET_DIR + "/" + name);
    }

    private static void copyAsset(Context context, String name, File target) throws IOException {
        try (InputStream in = openAsset(context, name);
             OutputStream out = new FileOutputStream(target)) {
            copy(in, out, null);
        }
    }

    private static String sha256(File file) throws IOException {
        MessageDigest digest = newDigest();
        try (InputStream in = new FileInputStream(file)) {
            copy(in, null, digest);
        }
        return hex(digest.digest());
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return hex.toString().toUpperCase(Locale.ROOT);
    }

    private static void copy(InputStream in, OutputStream out, MessageDigest digest)
            throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (out != null) out.write(buffer, 0, count);
            if (digest != null) digest.update(buffer, 0, count);
        }
    }

    private static final class Installed {
        final long version;
        final File apk;

        Installed(long version, File apk) {
            this.version = version;
            this.apk = apk;
        }
    }
}
