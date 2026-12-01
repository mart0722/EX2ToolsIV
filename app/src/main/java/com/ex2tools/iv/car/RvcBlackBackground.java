package com.ex2tools.iv.car;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.ReadOnly;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Temporarily replaces the reverse-camera background and obstacle graphics
 * with the same black/yellow assets used by Sapo. The changes are made with
 * bind mounts; /system is not modified and the effect disappears on reboot.
 */
public final class RvcBlackBackground {

    public static final String TARGET_BG =
            "/system/etc/automotive/evsapp/rvc/rvc_left_bg.png";
    public static final String TARGET_DIR =
            "/system/etc/automotive/evsapp/rvc";
    private static final String[] TARGET_DIRS = {
            "/system/etc/automotive/evsapp/rvc",
            "/vendor/etc/automotive/evsapp/rvc"
    };
    private static final String[] BG_NAMES = {
            "rvc_left_bg.png",
            "rvc_right_bg.png",
            "rvc_bg.png",
            "rvc_background.png"
    };
    private static final String TMP_BG = "/data/local/tmp/rvc_black_bg.png";
    private static final String TMP_DIR = "/data/local/tmp/rvc_overlay";
    private static final String SERVICE = "evsapp";
    private static final int[] LOCAL_ADB_PORTS = {5555, 65010};
    private static volatile Boolean localAdbUsable;
    private static volatile Boolean suUsable;
    private static volatile String lastMessage = "";
    private static final AtomicBoolean RETRYING = new AtomicBoolean(false);

    private static final String[] YELLOW = {
            "avm_obstacle_distance_cm.png",
            "avm_obstacle_distance_num0.png",
            "avm_obstacle_distance_num1.png",
            "avm_obstacle_distance_num2.png",
            "avm_obstacle_distance_num3.png",
            "avm_obstacle_distance_num4.png",
            "avm_obstacle_distance_num5.png",
            "avm_obstacle_distance_num6.png",
            "avm_obstacle_distance_num7.png",
            "avm_obstacle_distance_num8.png",
            "avm_obstacle_distance_num9.png"
    };

    private RvcBlackBackground() {
    }

    public static synchronized boolean apply(Context c) {
        List<String> targets = findTargets(c);
        if (targets.isEmpty()) {
            lastMessage = "TARGET_MISSING";
            LogStore.add(c, "rvc black target missing in " + String.join(", ", TARGET_DIRS));
            return false;
        }
        if (!copyAssets(c)) {
            lastMessage = "SRC_FAIL";
            return false;
        }
        String out = runBest(buildApplyScript(targets), "BIND_OK");
        lastMessage = shortOutput(out);
        LogStore.add(c, "rvc black apply " + targets + ": " + lastMessage);
        return out.contains("BIND_OK");
    }

    /**
     * Boot-safe entry point: a running bind mount survives an app update, so
     * re-use it instead of restarting the camera service a second time.
     */
    public static synchronized boolean applyIfNeeded(Context c) {
        if (isApplied(c)) {
            LogStore.add(c, "rvc black boot: already mounted");
            lastMessage = "ALREADY_MOUNTED";
            return true;
        }
        return apply(c);
    }

    /**
     * adbd and the camera service are not always ready when BOOT_COMPLETED is
     * delivered, so retry with increasing delays instead of failing once.
     */
    public static void scheduleBootRetries(Context context) {
        if (!Prefs.rvcBlackBackground(context) || !RETRYING.compareAndSet(false, true)) {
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
                    if (!Prefs.rvcBlackBackground(app)) return;
                    if (applyIfNeeded(app)) {
                        LogStore.add(app, "rvc black retry: applied after " + delay + " ms");
                        return;
                    }
                }
                LogStore.add(app, "rvc black retry: gave up, last=" + lastMessage);
            } catch (InterruptedException ignored) {
            } finally {
                RETRYING.set(false);
            }
        }, "rvc-black-retry").start();
    }

    public static synchronized boolean remove(Context c) {
        String out = runBest(buildRemoveScript(), "LIVRE");
        lastMessage = shortOutput(out);
        LogStore.add(c, "rvc black remove: " + lastMessage);
        return out.contains("LIVRE");
    }

    public static boolean isApplied(Context c) {
        StringBuilder sh = new StringBuilder();
        for (String dir : TARGET_DIRS) {
            for (String name : BG_NAMES) {
                String target = dir + "/" + name;
                sh.append("grep -F \" ").append(target)
                        .append(" \" /proc/mounts >/dev/null 2>&1 && { echo Y; exit 0; }\n");
            }
        }
        sh.append("echo N\n");
        String out = runBest(sh.toString(), "Y");
        return out.trim().endsWith("Y");
    }

    public static String lastMessage() {
        return lastMessage == null ? "" : lastMessage;
    }

    private static List<String> findTargets(Context c) {
        StringBuilder sh = new StringBuilder();
        for (String dir : TARGET_DIRS) {
            for (String name : BG_NAMES) {
                String p = dir + "/" + name;
                sh.append("if [ -f ").append(q(p)).append(" ]; then echo ")
                        .append(q(p)).append("; fi\n");
            }
        }
        String out = runBest(sh.toString(), "/rvc");
        String[] lines = out.split("\\r?\\n");
        List<String> targets = new ArrayList<>();
        for (String line : lines) {
            String value = line.trim();
            if (value.isEmpty() || !value.endsWith(".png") || value.startsWith("SCRIPT_")) {
                continue;
            }
            if (!targets.contains(value)) targets.add(value);
        }
        return targets;
    }

    private static boolean copyAssets(Context c) {
        File cache = c.getCacheDir();
        if (!copyAsset(c, "rvc_black_bg.png", new File(cache, "rvcstage_black.png"))) {
            return false;
        }
        for (String name : YELLOW) {
            // Like Sapo, a missing auxiliary yellow asset must not abort the
            // black background replacement.
            copyAsset(c, "rvc_yellow/" + name,
                    new File(cache, "rvcstage_" + name));
        }

        StringBuilder sh = new StringBuilder();
        sh.append("mkdir -p ").append(q(TMP_DIR)).append(" 2>/dev/null || true\n");
        sh.append("cp -f ").append(q(new File(cache, "rvcstage_black.png").getAbsolutePath()))
                .append(" ").append(q(TMP_BG)).append(" 2>&1 || true\n");
        for (String name : YELLOW) {
            sh.append("cp -f ")
                    .append(q(new File(cache, "rvcstage_" + name).getAbsolutePath()))
                    .append(" ").append(q(TMP_DIR + "/" + name)).append(" 2>&1 || true\n");
        }
        sh.append("chown root:root ").append(q(TMP_BG)).append(" 2>/dev/null || true\n");
        sh.append("chmod 644 ").append(q(TMP_BG)).append(" 2>/dev/null || true\n");
        sh.append("restorecon -v ").append(q(TMP_BG)).append(" 2>/dev/null || true\n");
        sh.append("chcon u:object_r:system_file:s0 ").append(q(TMP_BG))
                .append(" 2>/dev/null || true\n");
        for (String name : YELLOW) {
            String p = TMP_DIR + "/" + name;
            sh.append("chown root:root ").append(q(p)).append(" 2>/dev/null || true\n");
            sh.append("chmod 644 ").append(q(p)).append(" 2>/dev/null || true\n");
            sh.append("restorecon -v ").append(q(p)).append(" 2>/dev/null || true\n");
            sh.append("chcon u:object_r:system_file:s0 ").append(q(p))
                    .append(" 2>/dev/null || true\n");
        }
        sh.append("sync 2>/dev/null || true\n");
        sh.append("[ -f ").append(q(TMP_BG)).append(" ] && echo SRC_DONE || echo SRC_FAIL\n");
        String out = runBest(sh.toString(), "SRC_DONE");
        LogStore.add(c, "rvc black assets: " + shortOutput(out));
        return out.contains("SRC_DONE");
    }

    private static boolean copyAsset(Context c, String asset, File target) {
        try (InputStream in = c.getAssets().open(asset);
             OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
            return true;
        } catch (Throwable t) {
            LogStore.add(c, "rvc asset copy failed " + asset + ": " + t);
            return false;
        }
    }

    private static String buildApplyScript(List<String> targets) {
        StringBuilder sh = new StringBuilder();
        sh.append("setenforce 0 2>/dev/null || true\n");
        sh.append("echo \"== rvc overlays bind ==\"\n");
        for (String target : targets) {
            appendBind(sh, target, TMP_BG);
            String dir = target.substring(0, target.lastIndexOf('/'));
            for (String name : YELLOW) {
                appendBind(sh, dir + "/" + name, TMP_DIR + "/" + name);
            }
        }
        sh.append("setprop ctl.restart ").append(SERVICE).append(" 2>/dev/null || true\n");
        sh.append("if grep -F \" ").append(targets.get(0))
                .append(" \" /proc/mounts >/dev/null 2>&1; then echo BIND_OK;"
                        + " else echo BIND_FAIL; fi\n");
        return sh.toString();
    }

    private static void appendBind(StringBuilder sh, String target, String source) {
        sh.append("if [ -f ").append(q(source)).append(" ] && [ -f ")
                .append(q(target)).append(" ]; then\n");
        sh.append("  _n=0; while grep -F \" ").append(target)
                .append(" \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do umount ")
                .append(q(target)).append(" 2>/dev/null || umount -l ")
                .append(q(target)).append(" 2>/dev/null || break; _n=$((_n+1)); done\n");
        sh.append("  chown root:root ").append(q(source)).append(" 2>&1 || true\n");
        sh.append("  chmod 644 ").append(q(source)).append(" 2>&1 || true\n");
        sh.append("  restorecon -v ").append(q(source)).append(" 2>&1 || true\n");
        sh.append("  chcon u:object_r:system_file:s0 ").append(q(source)).append(" 2>&1 || true\n");
        sh.append("  restorecon -v ").append(q(target)).append(" 2>&1 || true\n");
        sh.append("  mount --bind ").append(q(source)).append(" ").append(q(target))
                .append(" 2>&1 && echo \"BOUND:").append(target)
                .append("\" || echo \"FAILBIND:").append(target).append("\"\n");
        sh.append("  chmod 644 ").append(q(target)).append(" 2>&1 || true\n");
        sh.append("  restorecon -v ").append(q(target)).append(" 2>&1 || true\n");
        sh.append("fi\n");
    }

    private static String buildRemoveScript() {
        StringBuilder sh = new StringBuilder();
        sh.append("echo \"== rvc overlays unbind ==\"\n");
        for (String dir : TARGET_DIRS) {
            for (String name : BG_NAMES) {
                appendUnbind(sh, dir + "/" + name);
            }
            for (String name : YELLOW) {
                appendUnbind(sh, dir + "/" + name);
            }
        }
        sh.append("setprop ctl.restart ").append(SERVICE).append(" 2>/dev/null || true\n");
        sh.append("if grep -E \" /(system|vendor)/etc/automotive/evsapp/rvc/.*\\.png \"")
                .append(" /proc/mounts >/dev/null 2>&1; then echo AINDA_MONTADO;"
                        + " else echo LIVRE; fi\n");
        return sh.toString();
    }

    private static void appendUnbind(StringBuilder sh, String target) {
        sh.append("_n=0; while grep -F \" ").append(target)
                .append(" \" /proc/mounts >/dev/null 2>&1 && [ $_n -lt 12 ]; do umount ")
                .append(q(target)).append(" 2>/dev/null || umount -l ")
                .append(q(target)).append(" 2>/dev/null || break; _n=$((_n+1)); done\n");
        sh.append("restorecon -v ").append(q(target)).append(" 2>/dev/null || true\n");
    }

    private static String runBest(String script, String successMarker) {
        String local = runLocalAdb(script);
        if (local != null && local.contains(successMarker)) return local;
        String su = runSu(script);
        if (su.contains(successMarker)) return su;
        String direct = runDirect(script);
        if (direct.contains(successMarker)) return direct;
        StringBuilder all = new StringBuilder();
        if (local != null) all.append("ADB: ").append(local).append('\n');
        if (!su.isEmpty()) all.append("SU: ").append(su).append('\n');
        all.append("DIRECT: ").append(direct);
        return all.toString();
    }

    private static String runLocalAdb(String script) {
        if (Boolean.FALSE.equals(localAdbUsable)) return null;
        for (int port : LOCAL_ADB_PORTS) {
            try {
                String out = AdbBigScript.run(script, 45000, (command, timeoutMs) ->
                        new LocalAdbClient("127.0.0.1", port).runShell(command, timeoutMs));
                localAdbUsable = true;
                return out;
            } catch (Throwable ignored) {
            }
        }
        localAdbUsable = false;
        return null;
    }

    /**
     * Some units have a usable su even when local adbd is not running; Shuber
     * uses the same fallback order (adbd -> su -> plain shell).
     */
    private static String runSu(String script) {
        if (Boolean.FALSE.equals(suUsable)) return "";
        Process process = null;
        try {
            process = new ProcessBuilder("su", "0", "sh", "-c", script)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroy();
                out.append("SU_TIMEOUT\n");
                suUsable = false;
            } else {
                suUsable = true;
            }
            return out.toString();
        } catch (Throwable t) {
            suUsable = false;
            return "SU_FAIL: " + t;
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static String runDirect(String script) {
        Process process = null;
        try {
            process = new ProcessBuilder("sh", "-c", script)
                    .redirectErrorStream(true)
                    .start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroy();
                out.append("SCRIPT_TIMEOUT\n");
            }
            return out.toString();
        } catch (Throwable t) {
            return "SCRIPT_ERROR: " + t;
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static String q(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static String shortOutput(String out) {
        if (out == null) return "";
        String value = out.replace('\n', ' ').trim();
        return value.length() > 600 ? value.substring(0, 600) : value;
    }
}
