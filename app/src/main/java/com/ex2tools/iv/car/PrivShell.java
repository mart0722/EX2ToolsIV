package com.ex2tools.iv.car;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Публичная обёртка над гитхабовским {@link PrivilegedShell}.
 *
 * <p>Транспорт тот же: локальный adbd {@code 5555}, затем {@code 65010},
 * затем {@code su 0 sh -c}, затем {@code sh -c}. Нужна модулям вне пакета
 * {@code car}, которым важен текст вывода и канал выполнения.
 */
public final class PrivShell {

    private static final int[] LOCAL_ADB_PORTS = {5555, 65010};
    private static volatile Boolean localAdbUsable;
    private static volatile Boolean suUsable;

    private PrivShell() {
    }

    /** Результат команды: текст вывода и признак, каким способом он получен. */
    public static final class Result {
        public final String output;
        public final String via;

        Result(String output, String via) {
            this.output = output == null ? "" : output;
            this.via = via;
        }
    }

    public static String run(String script, int timeoutMs) {
        return exec(script, timeoutMs).output;
    }

    public static Result exec(String script, int timeoutMs) {
        String local = runLocalAdb(script, timeoutMs);
        if (local != null) return new Result(local, "adb");
        String su = runSu(script, timeoutMs);
        if (suOk(su)) return new Result(su, "su");
        return new Result(runDirect(script, timeoutMs), "sh");
    }

    private static boolean suOk(String su) {
        return su != null && !su.startsWith("SU_FAIL:") && !su.startsWith("SU_TIMEOUT");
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
        if (Boolean.FALSE.equals(suUsable)) return "SU_FAIL: unavailable";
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
                while ((line = reader.readLine()) != null) out.append(line).append('\n');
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
