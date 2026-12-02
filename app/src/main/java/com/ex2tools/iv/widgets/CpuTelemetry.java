package com.ex2tools.iv.widgets;

import android.content.Context;
import android.os.CpuUsageInfo;
import android.os.HardwarePropertiesManager;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class CpuTelemetry {
    static final long SAMPLE_MS = 3000L;
    private static final long MAX_SAMPLE_GAP_MS = 5 * SAMPLE_MS;
    private static final File PROC_STAT = new File("/proc/stat");
    private static final File THERMAL = new File("/sys/class/thermal");

    record Reading(Integer loadPercent, Integer temperatureCelsius) {}
    private record Counters(long active, long total) {}

    private static volatile Reading latest = new Reading(null, null);
    private static long lastSampleAt = -SAMPLE_MS;
    private static CpuUsageInfo[] previousCores;
    private static Counters previousProc;
    private static List<File> cpuTemperatureFiles;
    private static boolean hardwareDenied;

    private CpuTelemetry() {}

    static Reading latest() {
        return latest;
    }

    /** Called by widget workers so binder and filesystem reads stay off the UI thread. */
    static synchronized Reading sample(Context context) {
        long now = SystemClock.elapsedRealtime();
        long gap = now - lastSampleAt;
        if (gap < SAMPLE_MS) return latest;
        lastSampleAt = now;
        PowerManager power = context.getSystemService(PowerManager.class);
        boolean interactive = power == null || power.isInteractive();
        if (!interactive || gap > MAX_SAMPLE_GAP_MS) {
            previousCores = null;
            previousProc = null;
        }
        if (!interactive) return latest;
        HardwarePropertiesManager hardware = hardwareDenied ? null
                : context.getSystemService(HardwarePropertiesManager.class);
        latest = new Reading(load(hardware), temperature(hardware));
        return latest;
    }

    private static Integer load(HardwarePropertiesManager hardware) {
        CpuUsageInfo[] cores = readCores(hardware);
        Integer percent = coreLoad(previousCores, cores);
        previousCores = cores;
        if (percent != null) {
            previousProc = null;
            return percent;
        }
        Counters proc = parseProcStat(readLine(PROC_STAT));
        Integer fallback = previousProc == null || proc == null ? null
                : loadPercent(proc.active - previousProc.active, proc.total - previousProc.total);
        previousProc = proc;
        return fallback;
    }

    private static CpuUsageInfo[] readCores(HardwarePropertiesManager hardware) {
        if (hardware == null) return null;
        try {
            return hardware.getCpuUsages();
        } catch (SecurityException e) {
            hardwareDenied = true;
        } catch (RuntimeException ignored) {
            // A vendor service can be temporarily unavailable.
        }
        return null;
    }

    private static Integer coreLoad(CpuUsageInfo[] previous, CpuUsageInfo[] current) {
        if (previous == null || current == null) return null;
        long active = 0;
        long total = 0;
        for (int i = 0; i < Math.min(previous.length, current.length); i++) {
            CpuUsageInfo before = previous[i];
            CpuUsageInfo after = current[i];
            if (before == null || after == null) continue;
            long deltaActive = after.getActive() - before.getActive();
            long deltaTotal = after.getTotal() - before.getTotal();
            if (deltaActive < 0 || deltaTotal <= 0 || deltaActive > deltaTotal) continue;
            active += deltaActive;
            total += deltaTotal;
        }
        return loadPercent(active, total);
    }

    private static Counters parseProcStat(String line) {
        if (line == null) return null;
        String[] fields = line.trim().split("\\s+");
        if (fields.length < 5 || !"cpu".equals(fields[0])) return null;
        long active = 0;
        long idle = 0;
        // The guest counters are already included in user/nice.
        try {
            for (int i = 1; i < Math.min(fields.length, 9); i++) {
                long ticks = Long.parseLong(fields[i]);
                if (ticks < 0) return null;
                if (i == 4 || i == 5) idle += ticks;
                else active += ticks;
            }
        } catch (NumberFormatException ignored) {
            return null;
        }
        return new Counters(active, active + idle);
    }

    private static Integer loadPercent(long active, long total) {
        if (active < 0 || total <= 0 || active > total) return null;
        return (int) Math.round(100.0 * active / total);
    }

    private static Integer temperature(HardwarePropertiesManager hardware) {
        float hottest = Float.NEGATIVE_INFINITY;
        if (hardware != null && !hardwareDenied) {
            try {
                float[] readings = hardware.getDeviceTemperatures(
                        HardwarePropertiesManager.DEVICE_TEMPERATURE_CPU,
                        HardwarePropertiesManager.TEMPERATURE_CURRENT);
                for (float value : readings) {
                    if (validTemperature(value)) hottest = Math.max(hottest, value);
                }
            } catch (SecurityException e) {
                hardwareDenied = true;
            } catch (RuntimeException ignored) {
                // Try the CPU thermal zones when the vendor HAL has no reading.
            }
        }
        if (Float.isFinite(hottest)) return Math.round(hottest);

        if (cpuTemperatureFiles == null) cpuTemperatureFiles = findCpuTemperatureFiles();
        for (File file : cpuTemperatureFiles) {
            String raw = readLine(file);
            if (raw == null) continue;
            try {
                float value = Float.parseFloat(raw) / 1000f;
                if (validTemperature(value)) hottest = Math.max(hottest, value);
            } catch (NumberFormatException ignored) {
                // Some thermal zones have no numeric value while offline.
            }
        }
        return Float.isFinite(hottest) ? Math.round(hottest) : null;
    }

    private static boolean validTemperature(float celsius) {
        return celsius >= -40f && celsius <= 150f;
    }

    private static List<File> findCpuTemperatureFiles() {
        List<File> temperatures = new ArrayList<>();
        try {
            File[] zones = THERMAL.listFiles((dir, name) -> name.startsWith("thermal_zone"));
            if (zones == null) return temperatures;
            for (File zone : zones) {
                String type = readLine(new File(zone, "type"));
                if (type != null && type.trim().toLowerCase(Locale.ROOT).startsWith("cpu")) {
                    temperatures.add(new File(zone, "temp"));
                }
            }
        } catch (SecurityException ignored) {
            // The firmware may restrict access to thermal sysfs.
        }
        return temperatures;
    }

    private static String readLine(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            return reader.readLine();
        } catch (IOException | SecurityException ignored) {
            return null;
        }
    }
}
