package com.ex2tools.iv.car;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.ReadOnly;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * TTL 65 setting: outgoing traffic leaves the head unit with TTL/Hop Limit 65.
 *
 * The rules are built by {@link Ttl65Script}: a dedicated mangle chain that skips
 * link-local and multicast traffic, so the USB link used by wired CarPlay keeps
 * working. Enabling requires the chain and its jumps to exist; disabling requires
 * them, and the unfiltered rules of older versions, to be gone. The preference is
 * updated by callers only after that verification succeeds.
 */
public final class Ttl65 {

    private static final int[] LOCAL_ADB_PORTS = {65010, 5555};
    private static volatile Boolean localAdbUsable;
    private static final AtomicBoolean bootPending = new AtomicBoolean();
    private static final int MAX_UNFINISHED_BOOT_APPLIES = 2;

    private Ttl65() {
    }

    /** Serialized: Settings, scenarios and the boot reapply must not interleave their scripts. */
    public static synchronized boolean apply(Context c, boolean enable) {
        String out = runBest(Ttl65Script.build(enable), Ttl65Script.OK);
        LogStore.add(c, "ttl65 " + (enable ? "on" : "off") + ": " + shortOutput(out));
        return out != null && out.contains(Ttl65Script.OK);
    }

    /**
     * Reapplies the rules 30 s after boot. The boot receiver fires for several
     * broadcasts per boot; only the first one schedules a reapply.
     */
    public static void applyOnBoot(Context c) {
        if (!bootPending.compareAndSet(false, true)) {
            LogStore.add(c, "ttl65 boot reapply: already scheduled");
            return;
        }
        try {
            try {
                Thread.sleep(30000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (!Prefs.ttl65(c)) return;
            // Safety net against a boot loop: if the last two boot reapplies started
            // but never finished (crash, hang, reboot mid-run), do not try again and
            // turn the setting off. Two, so one power-off during the run is forgiven.
            int unfinished = Prefs.ttl65BootUnfinished(c);
            if (unfinished >= MAX_UNFINISHED_BOOT_APPLIES) {
                Prefs.setTtl65(c, false);
                Prefs.setTtl65BootUnfinished(c, 0);
                LogStore.add(c, "ttl65 boot reapply: skipped, " + unfinished
                        + " previous runs did not finish; setting turned off");
                return;
            }
            Prefs.setTtl65BootUnfinished(c, unfinished + 1);
            boolean ok = apply(c, true);
            Prefs.setTtl65BootUnfinished(c, 0);
            LogStore.add(c, "ttl65 boot reapply: " + (ok ? "ok" : "failed"));
        } finally {
            bootPending.set(false);
        }
    }

    private static String runBest(String script, String successMarker) {
        String local = runLocalAdb(script);
        if (local != null && local.contains(successMarker)) return local;
        String direct = runDirect(script);
        if (direct.contains(successMarker)) return direct;
        if (local == null) return direct;
        return local + "\nDIRECT:\n" + direct;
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

    private static String runDirect(String script) {
        Process process = null;
        try {
            process = new ProcessBuilder("sh", "-c", script)
                    .redirectErrorStream(true)
                    .start();
            // Read on a separate thread so the timeout below really applies: apply()
            // is serialized, and a hung script must not block every later caller.
            final StringBuffer out = new StringBuffer();
            final Process p = process;
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(
                        p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        out.append(line).append('\n');
                    }
                } catch (Throwable ignored) {
                }
            }, "ttl65-out");
            reader.setDaemon(true);
            reader.start();
            if (!process.waitFor(45, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                out.append("SCRIPT_TIMEOUT\n");
            }
            reader.join(2000L);
            return out.toString();
        } catch (Throwable t) {
            return "SCRIPT_ERROR: " + t;
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static String shortOutput(String out) {
        if (out == null) return "";
        String value = out.replace('\n', ' ').trim();
        return value.length() > 600 ? value.substring(0, 600) : value;
    }
}
