package com.ex2tools.iv.car;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Runs privileged shell scripts through local adbd first, then su, then the
 * app shell. This matches the fallback order used by Sapo/Shuber on the head
 * unit.
 */
final class PrivilegedShell {

    private static final int[] LOCAL_ADB_PORTS = {5555, 65010};
    private static volatile Boolean localAdbUsable;
    private static volatile Boolean suUsable;

    private PrivilegedShell() {
    }

    static String runBest(String script, String successMarker, int timeoutMs) {
        String local = runLocalAdb(script, timeoutMs);
        if (local != null && local.contains(successMarker)) return local;
        String su = runSu(script, timeoutMs);
        if (su.contains(successMarker)) return su;
        String direct = runDirect(script, timeoutMs);
        if (direct.contains(successMarker)) return direct;

        StringBuilder all = new StringBuilder();
        if (local != null) all.append("ADB: ").append(local).append('\n');
        if (!su.isEmpty()) all.append("SU: ").append(su).append('\n');
        all.append("DIRECT: ").append(direct);
        return all.toString();
    }

    private static String runLocalAdb(String script, int timeoutMs) {
        if (Boolean.FALSE.equals(localAdbUsable)) return null;
        for (int port : LOCAL_ADB_PORTS) {
            try {
                String out = AdbBigScript.run(script, timeoutMs, (command, commandTimeout) ->
                        new LocalAdbClient("127.0.0.1", port)
                                .runShell(command, commandTimeout));
                localAdbUsable = true;
                return out;
            } catch (Throwable ignored) {
            }
        }
        localAdbUsable = false;
        return null;
    }

    private static String runSu(String script, int timeoutMs) {
        if (Boolean.FALSE.equals(suUsable)) return "";
        return runProcess(new String[]{"su", "0", "sh", "-c", script}, timeoutMs, true);
    }

    private static String runDirect(String script, int timeoutMs) {
        return runProcess(new String[]{"sh", "-c", script}, timeoutMs, false);
    }

    private static String runProcess(String[] command, int timeoutMs, boolean su) {
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectErrorStream(true).start();
            StringBuilder out = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.append(line).append('\n');
                }
            }
            if (!process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
                process.destroy();
                out.append(su ? "SU_TIMEOUT\n" : "SCRIPT_TIMEOUT\n");
                if (su) suUsable = false;
            } else if (su) {
                suUsable = true;
            }
            return out.toString();
        } catch (Throwable t) {
            if (su) suUsable = false;
            return (su ? "SU_FAIL: " : "SCRIPT_ERROR: ") + t;
        } finally {
            if (process != null) process.destroy();
        }
    }
}
