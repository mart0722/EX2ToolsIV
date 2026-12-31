package com.ex2tools.iv.apps;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.util.AtomicFile;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.R;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

/**
 * Installs/restores the patched GeelyAutoKeyServer.
 *
 * <p>One universal patched keyserver APK (the 1121 build) is used for all
 * supported head-unit builds, the same way the StarApps plugins work across
 * 1111/1114/1121. The currently installed original APK is backed up before
 * replacing it; restore installs that backup (using the downgrade flag when
 * the universal patch has a newer versionCode).</p>
 */
public final class SteeringPatch {
    public static final String PACKAGE = "com.flyme.auto.keyserver";
    static final String INSTALL = "steering_patch_install";
    static final String RESTORE = "steering_patch_restore";

    private static final String ASSET_DIR = "steering";
    private static final String PATCH_ASSET =
            "GeelyAutoKeyServer-26052410-62b94ffa-climate.apk";
    private static final String PATCH_HASH =
            "CE2261A1EB5EFD2829FFF337332DA148240C1DAF73868D78CF18982052B7AFA4";
    private static volatile String lastFailure;

    private static final String BACKUP_PREFIX = "GeelyAutoKeyServer-original-";
    private static final String FORCED_BACKUP_NAME =
            "GeelyAutoKeyServer-forced-original.apk";
    private static final String FORCED_HASH_NAME =
            "GeelyAutoKeyServer-forced-original.sha256";

    // Old version-specific backups/patches from 2.4.0/2.4.1-test. Used only
    // to recover the true factory APK when replacing an older patched build.
    private static final Legacy[] LEGACY = {
            new Legacy(25102118L, "8e16d841",
                    "8E16D841931244250FA4C0B97A9CD30AB61DE658311A5FD063C0856B5FC619E3",
                    "70645B6B933546DF3C1059A4F5486C7DDE62EF29174CBA6F1BDC9E0B2B189D3C"),
            new Legacy(26030420L, "586cd35d",
                    "586CD35D9C7DE0BBADDED94B4F9378FDB720CC78DBB544626A041F6D70FACFBA",
                    "58493A9F5A76A94FC29CA02593B59F66FCDFE6E4C6CCE989A689F6244DC72E3C"),
            new Legacy(26052410L, "62b94ffa",
                    "62B94FFA72E5E4BB81FCE4882750530089CAB94FCB286C1FCEA288F71781FA73",
                    "CE2261A1EB5EFD2829FFF337332DA148240C1DAF73868D78CF18982052B7AFA4")
    };

    private record Legacy(long version, String hashPrefix, String originalHash,
                          String patchedHash) {
    }

    private record Installed(long version, File apk) {
    }

    private SteeringPatch() {
    }

    public record State(int message, boolean canInstall, boolean canRestore, boolean patched) {
        public boolean busy() {
            return message == R.string.steering_patch_busy;
        }
    }

    public static State readState(Context context) {
        try {
            if (hasPendingInstall(context)) {
                return new State(R.string.steering_patch_busy, false, false, false);
            }
            Installed installed = findInstalled(context);
            if (installed == null) {
                return new State(R.string.steering_patch_service_missing, false, false, false);
            }
            String hash = sha256(installed.apk());
            if (PATCH_HASH.equalsIgnoreCase(hash)) {
                boolean canRestore = hasForcedBackup(context);
                int message = canRestore ? R.string.steering_patch_installed
                        : R.string.steering_patch_missing_backup;
                return new State(message, false, canRestore, true);
            }
            if (!hasAsset(context, PATCH_ASSET)) {
                return new State(R.string.steering_patch_missing_asset, false, false, false);
            }
            return new State(R.string.steering_patch_stock, true, false, false);
        } catch (PackageManager.NameNotFoundException e) {
            return new State(R.string.steering_patch_service_missing, false, false, false);
        } catch (IOException | RuntimeException e) {
            LogStore.add(context, "steering patch status: " + e);
            return new State(R.string.steering_patch_status_failed, false, false, false);
        }
    }

    public static synchronized void change(Context context, boolean install) throws Exception {
        if (hasPendingInstall(context)) throw new IOException("Keyserver install already pending");

        Installed installed = findInstalled(context);
        if (installed == null) throw new IOException("Keyserver APK unavailable");
        String currentHash = sha256(installed.apk());

        File replacement;
        boolean temporary = false;
        boolean patchedNow = PATCH_HASH.equalsIgnoreCase(currentHash);

        if (install) {
            if (patchedNow) throw new IOException("Keyserver is already patched");
            if (!hasAsset(context, PATCH_ASSET)) {
                throw new IOException("Patch APK is not bundled");
            }
            if (!hasForcedBackup(context)) {
                File legacy = legacyOriginalBackup(context, installed, currentHash);
                if (legacy != null) {
                    LogStore.add(context, "keyserver: using legacy factory backup ("
                            + installed.version() + ")");
                    saveForcedBackup(context, legacy);
                } else {
                    saveForcedBackup(context, installed.apk());
                }
            }
            replacement = File.createTempFile("keyserver-patch-", ".apk", context.getCacheDir());
            temporary = true;
            copyAsset(context, PATCH_ASSET, replacement);
            String patchHash = sha256(replacement);
            if (!PATCH_HASH.equalsIgnoreCase(patchHash)) {
                throw new IOException("Unexpected replacement APK checksum: got "
                        + patchHash + " expected " + PATCH_HASH
                        + " installed " + currentHash);
            }
        } else {
            if (!patchedNow) throw new IOException("Unexpected installed keyserver APK");
            replacement = forcedBackupFile(context);
            String expected = readForcedBackupHash(context);
            if (!replacement.isFile() || expected == null
                    || !expected.equalsIgnoreCase(sha256(replacement))) {
                throw new IOException("Forced original keyserver backup is missing");
            }
            LogStore.add(context, "keyserver: restoring original backup");
        }

        try {
            ApkInfo info = AppsRepository.inspect(context, replacement);
            boolean knownSigner = validSigner(info.signer) && validSigner(info.installedSigner)
                    && info.signer.equals(info.installedSigner);
            if (!PACKAGE.equals(info.packageName) || !knownSigner) {
                throw new IOException("Unexpected keyserver package or certificate: pkg="
                        + info.packageName + " signer=" + info.signer
                        + " installedSigner=" + info.installedSigner);
            }

            Installed current = findInstalled(context);
            if (current == null || !installed.apk().equals(current.apk())
                    || !currentHash.equalsIgnoreCase(sha256(current.apk()))) {
                throw new IOException("The keyserver APK changed while preparing installation");
            }

            // The universal patch may be newer/equal-version; restoring the
            // saved factory build may be older. Allow the version change in
            // both directions; package and signer were checked above.
            AppsRepository.install(context, replacement, info, install ? INSTALL : RESTORE, true);
        } finally {
            if (temporary) replacement.delete();
        }
    }

    public static void rememberFailure(String reason) {
        lastFailure = reason;
    }

    public static String takeFailure() {
        String reason = lastFailure;
        lastFailure = null;
        return reason;
    }

    public static String describeFailure(Context context, Throwable error) {
        String raw = error == null ? "" : error.getMessage();
        if (raw == null || raw.isEmpty()) {
            raw = error == null ? "" : error.toString();
        }
        if (raw.startsWith("Unexpected replacement APK checksum")) {
            return context.getString(R.string.steering_patch_fail_checksum, raw);
        }
        if (raw.startsWith("Unexpected keyserver package or certificate")) {
            return context.getString(R.string.steering_patch_fail_signer, raw);
        }
        if ("Keyserver install already pending".equals(raw)) {
            return context.getString(R.string.steering_patch_fail_pending);
        }
        if ("Keyserver APK unavailable".equals(raw)) {
            return context.getString(R.string.steering_patch_service_missing);
        }
        if ("Keyserver is already patched".equals(raw)) {
            return context.getString(R.string.steering_patch_fail_already);
        }
        if ("Patch APK is not bundled".equals(raw)) {
            return context.getString(R.string.steering_patch_missing_asset);
        }
        if ("Forced original keyserver backup is missing".equals(raw)) {
            return context.getString(R.string.steering_patch_missing_backup);
        }
        if ("Unexpected installed keyserver APK".equals(raw)) {
            return context.getString(R.string.steering_patch_fail_not_patched);
        }
        if ("The keyserver APK changed while preparing installation".equals(raw)) {
            return context.getString(R.string.steering_patch_fail_changed);
        }
        if ("Forced original APK backup could not be verified".equals(raw)) {
            return context.getString(R.string.steering_patch_fail_backup);
        }
        return context.getString(R.string.steering_patch_fail_generic, raw);
    }

    public static String describeInstallFailure(Context context, int status, String message) {
        String detail = message == null || message.isEmpty()
                ? ("status " + status) : message;
        return context.getString(R.string.steering_patch_fail_installer, status, detail);
    }

    private static File legacyOriginalBackup(Context context, Installed installed,
                                              String currentHash) {
        for (Legacy item : LEGACY) {
            boolean isLegacyPatch = item.patchedHash().equalsIgnoreCase(currentHash);
            boolean sameVersion = item.version() == installed.version();
            if (!isLegacyPatch && !sameVersion) continue;
            File file = new File(context.getFilesDir(),
                    BACKUP_PREFIX + item.version() + "-" + item.hashPrefix() + ".apk");
            if (!file.isFile()) continue;
            try {
                if (item.originalHash().equalsIgnoreCase(sha256(file))) return file;
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    private static boolean validSigner(String signer) {
        return signer != null && !signer.isEmpty() && !"??".equals(signer);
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

    private static Installed findInstalled(Context context) throws PackageManager.NameNotFoundException {
        PackageInfo info = context.getPackageManager().getPackageInfo(PACKAGE, 0);
        ApplicationInfo app = info.applicationInfo;
        if (app == null || app.sourceDir == null
                || (app.splitSourceDirs != null && app.splitSourceDirs.length > 0)) {
            return null;
        }
        return new Installed(info.getLongVersionCode(), new File(app.sourceDir));
    }

    private static File forcedBackupFile(Context context) {
        return new File(context.getFilesDir(), FORCED_BACKUP_NAME);
    }

    private static File forcedHashFile(Context context) {
        return new File(context.getFilesDir(), FORCED_HASH_NAME);
    }

    private static void saveForcedBackup(Context context, File installed) throws IOException {
        AtomicFile apk = new AtomicFile(forcedBackupFile(context));
        FileOutputStream out = apk.startWrite();
        String hash;
        try {
            MessageDigest digest = newDigest();
            try (InputStream in = new FileInputStream(installed)) {
                copy(in, out, digest);
            }
            out.getFD().sync();
            hash = hex(digest.digest());
        } catch (IOException | RuntimeException e) {
            apk.failWrite(out);
            throw e;
        }
        apk.finishWrite(out);
        if (!hash.equalsIgnoreCase(sha256(apk.getBaseFile()))) {
            throw new IOException("Forced original APK backup could not be verified");
        }

        AtomicFile hashFile = new AtomicFile(forcedHashFile(context));
        FileOutputStream hashOut = hashFile.startWrite();
        try {
            hashOut.write((hash + "\n").getBytes(StandardCharsets.US_ASCII));
            hashOut.getFD().sync();
            hashFile.finishWrite(hashOut);
        } catch (IOException | RuntimeException e) {
            hashFile.failWrite(hashOut);
            throw e;
        }
    }

    private static boolean hasForcedBackup(Context context) throws IOException {
        File apk = forcedBackupFile(context);
        String expected = readForcedBackupHash(context);
        return apk.isFile() && expected != null && expected.equalsIgnoreCase(sha256(apk));
    }

    private static String readForcedBackupHash(Context context) {
        File file = forcedHashFile(context);
        if (!file.isFile()) return null;
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            copy(in, out, null);
            return new String(out.toByteArray(), StandardCharsets.US_ASCII).trim();
        } catch (Throwable t) {
            return null;
        }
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
        return hex.toString();
    }

    private static void copy(InputStream in, OutputStream out, MessageDigest digest) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (out != null) out.write(buffer, 0, count);
            if (digest != null) digest.update(buffer, 0, count);
        }
    }
}
