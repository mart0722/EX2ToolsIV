package com.ex2tools.iv.car;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.apps.ApkDelta;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the stock temperature slider with digits on the bottom system bar
 * and in the climate app.
 *
 * <p>The stock system APKs are never modified on disk. A patched APK is
 * reconstructed from a bundled delta (factory APK + delta asset), staged in
 * /data/local/hvac-digital and bind-mounted over the installed base APK. The
 * persistent properties persist.sys.hvacdigital.* switch the new rendering on
 * and off. Removing the bind mounts and setting the properties back to zero
 * restores the stock appearance.</p>
 */
public final class HvacDigitalPatch {

    private static final String ROOT = "/data/local/hvac-digital";
    private static final String ASSET_DIR = "hvac";
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");
    private static final AtomicBoolean RETRYING = new AtomicBoolean(false);
    private static volatile String lastMessage = "";

    private static final Spec SYSTEM_UI = new Spec(
            "systemui",
            "com.flyme.auto.systemuiplugin",
            "/system/app/GeelyAutoSystemUIPlugin/GeelyAutoSystemUIPlugin.apk",
            "7c161db514ade56674a8e0720b2d4c9b7e04b1c3df4a8b524a443e45ed592170",
            "327ba24421c1b549e844b076dbcc11a90f13c08eb068b334b00c914e3f9d152e",
            "plugin-1114.patch");

    private static final Spec CLIMATE = new Spec(
            "climate",
            "com.flyme.auto.hvac",
            "/system/app/GeelyAutoClimate/GeelyAutoClimate.apk",
            "fdbe4fc8b44a21b1a6312af97363f9d329bc58d95ef252470e404bcc0f2ca800",
            "2e24859b4ebd9e05da59a2d027dfea9c0617b50bec9ecf2ab8db6eef0781f10e",
            "climate.patch");

    private static final Spec[] SPECS = {SYSTEM_UI, CLIMATE};

    private record Spec(String kind, String pkg, String factoryPath,
                        String sourceHash, String targetHash, String assetName) {
    }

    private record Prepared(Spec spec, File file, boolean needsMount) {
    }

    private HvacDigitalPatch() {
    }

    public static synchronized boolean apply(Context context) {
        try {
            List<Prepared> prepared = new ArrayList<>();
            for (Spec spec : SPECS) {
                prepared.add(prepare(context, spec));
            }

            List<Prepared> mounts = new ArrayList<>();
            for (Prepared item : prepared) {
                if (item.needsMount()) mounts.add(item);
            }
            if (!mounts.isEmpty()) {
                String staged = PrivilegedShell.runBest(buildStageScript(mounts),
                        "HVAC_STAGE_OK", 180000);
                if (!staged.contains("HVAC_STAGE_OK")) {
                    lastMessage = shortOutput(staged);
                    LogStore.add(context, "hvac digital stage failed: " + lastMessage);
                    return false;
                }
                for (Prepared item : mounts) {
                    if (!item.file().delete()) {
                        LogStore.add(context, "hvac digital cache not removed: "
                                + item.file().getName());
                    }
                }
            }

            String output = PrivilegedShell.runBest(buildApplyScript(prepared),
                    "HVAC_DIGITAL_OK", 240000);
            lastMessage = shortOutput(output);
            boolean ok = output.contains("HVAC_DIGITAL_OK");
            if (!ok) {
                LogStore.add(context, "hvac digital apply failed: " + lastMessage);
                // A mount could have succeeded before a later step failed.
                PrivilegedShell.runBest(buildRemoveScript(),
                        "HVAC_DIGITAL_OFF", 120000);
                lastMessage = "apply failed: " + lastMessage;
            } else {
                LogStore.add(context, "hvac digital apply: " + lastMessage);
            }
            return ok;
        } catch (Throwable t) {
            lastMessage = t.getMessage() == null ? t.toString() : t.getMessage();
            LogStore.add(context, "hvac digital apply error: " + t);
            return false;
        }
    }

    public static synchronized boolean remove(Context context) {
        try {
            String output = PrivilegedShell.runBest(buildRemoveScript(),
                    "HVAC_DIGITAL_OFF", 180000);
            lastMessage = shortOutput(output);
            boolean ok = output.contains("HVAC_DIGITAL_OFF");
            LogStore.add(context, "hvac digital remove " + (ok ? "ok: " : "failed: ")
                    + lastMessage);
            return ok;
        } catch (Throwable t) {
            lastMessage = t.getMessage() == null ? t.toString() : t.getMessage();
            LogStore.add(context, "hvac digital remove error: " + t);
            return false;
        }
    }

    /** Boot entry point: bind mounts do not survive a reboot. */
    public static void scheduleBootRetries(Context context) {
        if (!Prefs.hvacDigital(context) || !RETRYING.compareAndSet(false, true)) {
            return;
        }
        Context app = context.getApplicationContext();
        new Thread(() -> {
            long[] delays = {15_000L, 30_000L, 60_000L, 120_000L};
            long waited = 0L;
            try {
                for (long delay : delays) {
                    long sleep = delay - waited;
                    if (sleep > 0) Thread.sleep(sleep);
                    waited = delay;
                    if (!Prefs.hvacDigital(app)) return;
                    if (applyIfNeeded(app)) {
                        LogStore.add(app, "hvac digital boot: applied after " + delay + " ms");
                        return;
                    }
                }
                LogStore.add(app, "hvac digital boot: gave up, last=" + lastMessage);
            } catch (InterruptedException ignored) {
            } finally {
                RETRYING.set(false);
            }
        }, "hvac-digital-boot").start();
    }

    private static boolean applyIfNeeded(Context context) {
        try {
            if (isFullyApplied()) {
                lastMessage = "already applied";
                LogStore.add(context, "hvac digital boot: already applied");
                return true;
            }
        } catch (Throwable t) {
            LogStore.add(context, "hvac digital state check: " + t);
        }
        return apply(context);
    }

    private static boolean isFullyApplied() {
        StringBuilder sh = new StringBuilder();
        sh.append("if [ \"$(getprop persist.sys.hvacdigital.temp)\" != \"1\" ]; then ")
                .append("echo HVAC_STATE_OFF; exit 0; fi\n");
        for (Spec spec : SPECS) {
            sh.append("DST=$(pm path ").append(spec.pkg())
                    .append(" 2>/dev/null | head -n1 | sed 's/^package://')\n");
            sh.append("[ -n \"$DST\" ] && [ -f \"$DST\" ] || { echo HVAC_STATE_OFF; exit 0; }\n");
            sh.append("if [ \"$(sha256sum \"$DST\" | awk '{print $1}')\" != \"")
                    .append(spec.targetHash()).append("\" ]; then\n");
            sh.append("  grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 || ")
                    .append("{ echo HVAC_STATE_OFF; exit 0; }\n");
            sh.append("fi\n");
        }
        sh.append("echo HVAC_STATE_ON\n");
        String out = PrivilegedShell.runBest(sh.toString(), "HVAC_STATE_ON", 120000);
        return out.contains("HVAC_STATE_ON");
    }

    private static InputStream openAsset(Context context, Spec spec) throws IOException {
        String name = ASSET_DIR + "/" + spec.assetName();
        try {
            return context.getAssets().open(name);
        } catch (IOException e) {
            return context.getAssets().open(name + ".gz");
        }
    }

    private static Prepared prepare(Context context, Spec spec) throws Exception {
        PackageManager pm = context.getPackageManager();
        ApplicationInfo info = pm.getApplicationInfo(spec.pkg(), 0);
        if (info.sourceDir == null) {
            throw new IOException(spec.pkg() + ": APK path unavailable");
        }
        File installed = new File(info.sourceDir);
        if (!installed.isFile()) {
            throw new IOException(spec.pkg() + ": APK not found");
        }

        String installedHash = hashOrDevice(installed);
        if (spec.targetHash().equalsIgnoreCase(installedHash)) {
            return new Prepared(spec, installed, false);
        }

        File base = null;
        if (spec.sourceHash().equalsIgnoreCase(installedHash)) {
            base = installed;
        } else {
            File factory = new File(spec.factoryPath());
            if (factory.isFile()) {
                String factoryHash = hashOrDevice(factory);
                if (spec.sourceHash().equalsIgnoreCase(factoryHash)) {
                    base = factory;
                }
            }
        }
        if (base == null) {
            throw new IOException(spec.pkg() + ": unsupported APK "
                    + installedHash.substring(0, 12));
        }
        base = readableBase(context, spec, base);

        File target = new File(context.getCacheDir(),
                "hvac-" + spec.kind() + "-" + spec.targetHash()
                        .substring(0, 8) + ".apk");
        if (!(target.isFile() && spec.targetHash().equalsIgnoreCase(hash(target)))) {
            if (target.exists() && !target.delete()) {
                throw new IOException(spec.kind() + ": cannot clear old target");
            }
            try (InputStream in = openAsset(context, spec)) {
                ApkDelta.apply(in, base, target);
            }
            if (!spec.targetHash().equalsIgnoreCase(hash(target))) {
                throw new IOException(spec.kind() + ": reconstructed APK mismatch");
            }
        }
        if (base.getName().startsWith("hvac-base-")) {
            //noinspection ResultOfMethodCallIgnored
            base.delete();
        }
        return new Prepared(spec, target, true);
    }

    /**
     * ApkDelta runs in the app process, so make sure the base APK is readable
     * by the app. System APKs normally are; if not, copy the file to the cache
     * through the privileged shell first.
     */
    private static File readableBase(Context context, Spec spec, File candidate)
            throws IOException {
        try {
            hash(candidate);
            return candidate;
        } catch (Exception ignored) {
        }
        File local = new File(context.getCacheDir(), "hvac-base-" + spec.kind() + ".apk");
        String script = "cp -f " + q(candidate.getAbsolutePath()) + " "
                + q(local.getAbsolutePath()) + " 2>/dev/null && chmod 644 "
                + q(local.getAbsolutePath()) + " 2>/dev/null; echo HVAC_BASE_DONE\n";
        String out = PrivilegedShell.runBest(script, "HVAC_BASE_DONE", 120000);
        if (!out.contains("HVAC_BASE_DONE") || !local.isFile()
                || !spec.sourceHash().equalsIgnoreCase(hash(local))) {
            throw new IOException(spec.kind() + ": factory APK is not readable");
        }
        return local;
    }

    private static String buildStageScript(List<Prepared> mounts) {
        StringBuilder sh = new StringBuilder();
        sh.append("set +e\n");
        sh.append("mkdir -p ").append(q(ROOT)).append(" ").append(q(ROOT + "/empty-oat"))
                .append(" 2>/dev/null || { echo HVAC_STAGE_FAIL; exit 1; }\n");
        sh.append("chmod 755 ").append(q(ROOT)).append(" ")
                .append(q(ROOT + "/empty-oat")).append(" 2>/dev/null\n");
        for (Prepared item : mounts) {
            Spec spec = item.spec();
            String staged = ROOT + "/" + spec.kind() + "-target.apk";
            sh.append("rm -f ").append(q(staged)).append(" 2>/dev/null\n");
            sh.append("cp -f ").append(q(item.file().getAbsolutePath()))
                    .append(" ").append(q(staged))
                    .append(" 2>/dev/null || { echo HVAC_STAGE_FAIL; exit 1; }\n");
            sh.append("chown root:root ").append(q(staged)).append(" 2>/dev/null\n");
            sh.append("chmod 644 ").append(q(staged)).append(" 2>/dev/null\n");
            sh.append("DST=$(pm path ").append(spec.pkg())
                    .append(" 2>/dev/null | head -n1 | sed 's/^package://')\n");
            sh.append("LABEL=$(ls -Z \"$DST\" 2>/dev/null | awk '{print $1}')\n");
            sh.append("if [ -n \"$LABEL\" ]; then chcon \"$LABEL\" ")
                    .append(q(staged)).append(" 2>/dev/null || true; else ")
                    .append("chcon u:object_r:system_app_file:s0 ").append(q(staged))
                    .append(" 2>/dev/null || true; fi\n");
            sh.append("[ \"$(sha256sum ").append(q(staged))
                    .append(" | awk '{print $1}')\" = \"").append(spec.targetHash())
                    .append("\" ] || { echo HVAC_STAGE_FAIL; exit 1; }\n");
        }
        sh.append("echo HVAC_STAGE_OK\n");
        return sh.toString();
    }

    private static String buildApplyScript(List<Prepared> prepared) {
        StringBuilder sh = new StringBuilder();
        sh.append("set +e\n");
        sh.append("mkdir -p ").append(q(ROOT)).append(" ").append(q(ROOT + "/empty-oat"))
                .append(" 2>/dev/null\n");
        sh.append("chmod 755 ").append(q(ROOT)).append(" ")
                .append(q(ROOT + "/empty-oat")).append(" 2>/dev/null\n");

        sh.append("setprop persist.sys.hvacdigital.temp 1\n");
        sh.append("setprop persist.sys.hvacdigital.batt 0\n");
        sh.append("setprop persist.sys.hvacdigital.exttemp 0\n");
        sh.append("[ \"$(getprop persist.sys.hvacdigital.temp)\" = \"1\" ] || { ")
                .append("echo HVAC_DIGITAL_FAIL_PROPS; exit 1; }\n");

        for (Prepared item : prepared) {
            if (!item.needsMount()) continue;
            Spec spec = item.spec();
            String staged = ROOT + "/" + spec.kind() + "-target.apk";
            sh.append("DST=$(pm path ").append(spec.pkg())
                    .append(" 2>/dev/null | head -n1 | sed 's/^package://')\n");
            sh.append("[ -n \"$DST\" ] && [ -f \"$DST\" ] || { ")
                    .append("echo HVAC_DIGITAL_FAIL_PATH; exit 1; }\n");
            sh.append("_n=0; while grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 ")
                    .append("&& [ $_n -lt 12 ]; do umount \"$DST\" 2>/dev/null || ")
                    .append("umount -l \"$DST\" 2>/dev/null || break; _n=$((_n+1)); done\n");
            sh.append("chown root:root ").append(q(staged)).append(" 2>/dev/null\n");
            sh.append("chmod 644 ").append(q(staged)).append(" 2>/dev/null\n");
            sh.append("LABEL=$(ls -Z \"$DST\" 2>/dev/null | awk '{print $1}')\n");
            sh.append("[ -z \"$LABEL\" ] || chcon \"$LABEL\" ").append(q(staged))
                    .append(" 2>/dev/null || true\n");
            sh.append("mount --bind ").append(q(staged))
                    .append(" \"$DST\" || { echo HVAC_DIGITAL_FAIL_MOUNT; exit 1; }\n");
            sh.append("OAT=${DST%/*}/oat\n");
            sh.append("if [ -d \"$OAT\" ] && ! grep -F \" $OAT \" /proc/mounts ")
                    .append(">/dev/null 2>&1; then\n");
            sh.append("  _n=0; while grep -F \" $OAT \" /proc/mounts ")
                    .append(">/dev/null 2>&1 && [ $_n -lt 12 ]; do umount \"$OAT\" ")
                    .append("2>/dev/null || umount -l \"$OAT\" 2>/dev/null || break; ")
                    .append("_n=$((_n+1)); done\n");
            sh.append("  chmod 755 ").append(q(ROOT + "/empty-oat"))
                    .append(" 2>/dev/null\n");
            sh.append("  chcon u:object_r:system_file:s0 ")
                    .append(q(ROOT + "/empty-oat")).append(" 2>/dev/null || true\n");
            sh.append("  mount --bind ").append(q(ROOT + "/empty-oat"))
                    .append(" \"$OAT\" 2>/dev/null || true\n");
            sh.append("fi\n");
            sh.append("grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 || { ")
                    .append("echo HVAC_DIGITAL_FAIL_MOUNT; exit 1; }\n");
        }

        appendRestart(sh);
        sh.append("echo HVAC_DIGITAL_OK\n");
        return sh.toString();
    }

    private static String buildRemoveScript() {
        StringBuilder sh = new StringBuilder();
        sh.append("set +e\n");
        for (Spec spec : SPECS) {
            sh.append("DST=$(pm path ").append(spec.pkg())
                    .append(" 2>/dev/null | head -n1 | sed 's/^package://')\n");
            sh.append("if [ -n \"$DST\" ]; then\n");
            sh.append("  _n=0; while grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 ")
                    .append("&& [ $_n -lt 12 ]; do umount \"$DST\" 2>/dev/null || ")
                    .append("umount -l \"$DST\" 2>/dev/null || break; _n=$((_n+1)); done\n");
            sh.append("  OAT=${DST%/*}/oat\n");
            sh.append("  _n=0; while grep -F \" $OAT \" /proc/mounts >/dev/null 2>&1 ")
                    .append("&& [ $_n -lt 12 ]; do umount \"$OAT\" 2>/dev/null || ")
                    .append("umount -l \"$OAT\" 2>/dev/null || break; _n=$((_n+1)); done\n");
            sh.append("  restorecon -v \"$DST\" 2>/dev/null || true\n");
            sh.append("  restorecon -v \"$OAT\" 2>/dev/null || true\n");
            sh.append("  grep -F \" $DST \" /proc/mounts >/dev/null 2>&1 && { ")
                    .append("echo HVAC_DIGITAL_FAIL_UNMOUNT; exit 1; }\n");
            sh.append("fi\n");
        }
        sh.append("setprop persist.sys.hvacdigital.temp 0\n");
        sh.append("setprop persist.sys.hvacdigital.batt 0\n");
        sh.append("setprop persist.sys.hvacdigital.exttemp 0\n");
        sh.append("[ \"$(getprop persist.sys.hvacdigital.temp)\" = \"0\" ] || { ")
                .append("echo HVAC_DIGITAL_FAIL_PROPS; exit 1; }\n");
        sh.append("rm -f ").append(q(ROOT + "/systemui-target.apk")).append(" ")
                .append(q(ROOT + "/climate-target.apk")).append(" 2>/dev/null\n");
        appendRestart(sh);
        sh.append("echo HVAC_DIGITAL_OFF\n");
        return sh.toString();
    }

    private static void appendRestart(StringBuilder sh) {
        sh.append("SYSUI=$(pidof com.android.systemui)\n");
        sh.append("if [ -n \"$SYSUI\" ]; then for P in $SYSUI; do kill -9 \"$P\" ")
                .append("2>/dev/null || { echo HVAC_DIGITAL_FAIL_RESTART; exit 1; }; ")
                .append("done; fi\n");
        sh.append("HVAC=$(pidof com.flyme.auto.hvac)\n");
        sh.append("if [ -n \"$HVAC\" ]; then for P in $HVAC; do kill -9 \"$P\" ")
                .append("2>/dev/null || true; done; fi\n");
        sh.append("sleep 1\n");
    }

    private static String hashOrDevice(File file) throws IOException {
        try {
            return hash(file);
        } catch (Exception e) {
            String value = deviceHash(file.getAbsolutePath());
            if (value == null) throw new IOException(file + ": cannot read APK", e);
            return value;
        }
    }

    private static String hash(File file) throws IOException {
        MessageDigest digest = digest();
        byte[] buffer = new byte[64 * 1024];
        try (FileInputStream in = new FileInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        }
        return hex(digest.digest());
    }

    private static String deviceHash(String path) {
        String script = "sha256sum " + q(path) + " 2>/dev/null; echo HVAC_HASH_DONE\n";
        String out = PrivilegedShell.runBest(script, "HVAC_HASH_DONE", 120000);
        Matcher matcher = SHA256.matcher(out);
        return matcher.find() ? matcher.group() : null;
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            out.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff));
        }
        return out.toString();
    }

    private static String q(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String shortOutput(String output) {
        if (output == null) return "";
        String value = output.replace('\n', ' ').trim();
        return value.length() > 600 ? value.substring(0, 600) : value;
    }

    public static String lastMessage() {
        return lastMessage == null ? "" : lastMessage;
    }
}
