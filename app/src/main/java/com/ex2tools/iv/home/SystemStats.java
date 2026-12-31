package com.ex2tools.iv.home;

import android.app.ActivityManager;
import android.content.Context;

import com.ex2tools.iv.car.PrivShell;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Locale;

/**
 * Нагрузка ГУ для информационной карточки: загрузка CPU, память, температура процессора.
 * Сначала читает /proc и /sys напрямую; если доступа нет — через привилегированную оболочку
 * (редко, не чаще раза в {@link #SHELL_PERIOD_MS}).
 */
final class SystemStats {

    static final class Snapshot {
        /** Загрузка CPU, %, либо -1. */
        int cpuPercent = -1;
        /** Температура CPU, °C, либо NaN. */
        float tempC = Float.NaN;
        long ramUsedMb = -1;
        long ramTotalMb = -1;
        /** Раздел данных, ГБ. */
        float storageUsedGb = Float.NaN;
        float storageTotalGb = Float.NaN;
        /** Время работы ГУ с последней загрузки, мс. */
        long uptimeMs = -1;

        int storagePercent() {
            if (Float.isNaN(storageTotalGb) || storageTotalGb <= 0f) return -1;
            return Math.round(storageUsedGb * 100f / storageTotalGb);
        }

        String storageText() {
            if (Float.isNaN(storageTotalGb) || storageTotalGb <= 0f) return "—";
            return String.format(Locale.US, "%.0f / %.0f ГБ", storageUsedGb, storageTotalGb);
        }

        String uptimeText() {
            if (uptimeMs < 0) return "—";
            long minutes = uptimeMs / 60000;
            long days = minutes / (24 * 60);
            long hours = (minutes / 60) % 24;
            long mins = minutes % 60;
            if (days > 0) return String.format(Locale.US, "%d д %d ч", days, hours);
            if (hours > 0) return String.format(Locale.US, "%d ч %d мин", hours, mins);
            return String.format(Locale.US, "%d мин", mins);
        }

        int ramPercent() {
            return ramTotalMb <= 0 ? -1 : (int) Math.round(ramUsedMb * 100.0 / ramTotalMb);
        }

        String ramText() {
            if (ramTotalMb <= 0) return "—";
            return String.format(Locale.US, "%.1f / %.1f ГБ", ramUsedMb / 1024f, ramTotalMb / 1024f);
        }
    }

    private static final long SHELL_PERIOD_MS = 6000;
    private static final String SHELL_SCRIPT =
            "head -n 1 /proc/stat; "
                    + "for z in /sys/class/thermal/thermal_zone*; do "
                    + "echo \"Z $(cat $z/type 2>/dev/null) $(cat $z/temp 2>/dev/null)\"; done";

    private long prevTotal = -1;
    private long prevIdle = -1;
    private long lastShellMs;
    private Snapshot lastShell;

    Snapshot read(Context c, boolean allowShell) {
        Snapshot s = new Snapshot();
        readMemory(c, s);
        readStorage(s);
        s.uptimeMs = android.os.SystemClock.elapsedRealtime();

        String stat = readFirstLine("/proc/stat");
        float temp = readTemperatureDirect();
        if (stat != null) s.cpuPercent = cpuPercent(stat);
        if (!Float.isNaN(temp)) s.tempC = temp;

        if ((stat == null || Float.isNaN(temp)) && allowShell) {
            Snapshot viaShell = readViaShell();
            if (viaShell != null) {
                if (stat == null) s.cpuPercent = viaShell.cpuPercent;
                if (Float.isNaN(temp)) s.tempC = viaShell.tempC;
            }
        }
        return s;
    }

    private void readMemory(Context c, Snapshot s) {
        try {
            ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            s.ramTotalMb = mi.totalMem / (1024 * 1024);
            s.ramUsedMb = (mi.totalMem - mi.availMem) / (1024 * 1024);
        } catch (Throwable ignored) {
        }
    }

    private void readStorage(Snapshot s) {
        try {
            android.os.StatFs fs = new android.os.StatFs(
                    android.os.Environment.getDataDirectory().getPath());
            double gb = 1024.0 * 1024.0 * 1024.0;
            double total = fs.getTotalBytes() / gb;
            double free = fs.getAvailableBytes() / gb;
            s.storageTotalGb = (float) total;
            s.storageUsedGb = (float) (total - free);
        } catch (Throwable ignored) {
        }
    }

    private int cpuPercent(String statLine) {
        String[] p = statLine.trim().split("\\s+");
        if (p.length < 8 || !p[0].equals("cpu")) return -1;
        try {
            long total = 0;
            for (int i = 1; i < Math.min(p.length, 9); i++) total += Long.parseLong(p[i]);
            long idle = Long.parseLong(p[4]) + Long.parseLong(p[5]);
            int result = -1;
            if (prevTotal >= 0 && total > prevTotal) {
                long dTotal = total - prevTotal;
                long dIdle = idle - prevIdle;
                result = (int) Math.max(0, Math.min(100, Math.round((dTotal - dIdle) * 100.0 / dTotal)));
            }
            prevTotal = total;
            prevIdle = idle;
            return result;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private float readTemperatureDirect() {
        float best = Float.NaN;
        float any = Float.NaN;
        for (int i = 0; i < 40; i++) {
            File dir = new File("/sys/class/thermal/thermal_zone" + i);
            if (!dir.exists()) {
                if (i > 12) break;
                continue;
            }
            String type = readFirstLine(dir.getPath() + "/type");
            String raw = readFirstLine(dir.getPath() + "/temp");
            float t = normalize(raw);
            if (Float.isNaN(t)) continue;
            any = Float.isNaN(any) ? t : Math.max(any, t);
            if (isCpuZone(type)) best = Float.isNaN(best) ? t : Math.max(best, t);
        }
        return Float.isNaN(best) ? any : best;
    }

    private Snapshot readViaShell() {
        long now = System.currentTimeMillis();
        if (lastShell != null && now - lastShellMs < SHELL_PERIOD_MS) return lastShell;
        lastShellMs = now;
        Snapshot s = new Snapshot();
        try {
            String out = PrivShell.run(SHELL_SCRIPT, 4000);
            if (out == null) return lastShell;
            float best = Float.NaN;
            float any = Float.NaN;
            for (String line : out.split("\\r?\\n")) {
                if (line.startsWith("cpu ")) {
                    s.cpuPercent = cpuPercent(line);
                } else if (line.startsWith("Z ")) {
                    String[] parts = line.substring(2).trim().split("\\s+");
                    if (parts.length < 2) continue;
                    float t = normalize(parts[parts.length - 1]);
                    if (Float.isNaN(t)) continue;
                    any = Float.isNaN(any) ? t : Math.max(any, t);
                    if (isCpuZone(parts[0])) best = Float.isNaN(best) ? t : Math.max(best, t);
                }
            }
            s.tempC = Float.isNaN(best) ? any : best;
        } catch (Throwable ignored) {
            return lastShell;
        }
        lastShell = s;
        return s;
    }

    private static boolean isCpuZone(String type) {
        if (type == null) return false;
        String t = type.toLowerCase(Locale.ROOT);
        return t.contains("cpu") || t.contains("soc") || t.contains("tsens") || t.contains("big")
                || t.contains("little") || t.contains("cluster") || t.contains("core")
                || t.startsWith("ap");
    }

    /** Температура в миллиградусах или градусах → °C; вне разумного диапазона — NaN. */
    private static float normalize(String raw) {
        if (raw == null) return Float.NaN;
        try {
            float v = Float.parseFloat(raw.trim());
            if (Math.abs(v) >= 1000f) v /= 1000f;
            return v >= 10f && v <= 130f ? v : Float.NaN;
        } catch (NumberFormatException e) {
            return Float.NaN;
        }
    }

    private static String readFirstLine(String path) {
        try (FileInputStream in = new FileInputStream(path)) {
            byte[] buf = new byte[512];
            int n = in.read(buf);
            if (n <= 0) return null;
            String s = new String(buf, 0, n);
            int nl = s.indexOf('\n');
            return nl >= 0 ? s.substring(0, nl) : s;
        } catch (IOException | SecurityException e) {
            return null;
        }
    }
}
