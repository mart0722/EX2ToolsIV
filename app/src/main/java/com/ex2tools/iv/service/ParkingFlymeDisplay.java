package com.ex2tools.iv.service;

import android.content.Context;
import android.provider.Settings;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

// PowerOffLeaveCarDialogFragment writes these separately from the PCM timer command.
final class ParkingFlymeDisplay {
    private static final String MENU = "LEAVE_CAR_NOT_POWER_OFF";
    private static final String END = "LEAVE_CAR_NOT_POWER_OFF_TIME_STR";
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH);

    private ParkingFlymeDisplay() {}

    static int index(int minutes) {
        return switch (minutes) {
            case 30 -> 1;
            case 60 -> 2;
            case 120 -> 3;
            default -> throw new IllegalArgumentException("Invalid parking duration " + minutes);
        };
    }

    static String end(LocalTime start, int minutes, String tomorrow) {
        LocalTime finish = start.plusMinutes(minutes);
        return (finish.isBefore(start) ? tomorrow : "") + CLOCK.format(finish);
    }

    static boolean sync(Context context, LocalTime start, int minutes) {
        try {
            var resolver = context.getContentResolver();
            int position = index(minutes);
            String prefix = "";
            if (start.plusMinutes(minutes).isBefore(start)) {
                prefix = "Завтра ";
                try {
                    String pkg = "com.flyme.auto.settings";
                    var resources = context.getPackageManager().getResourcesForApplication(pkg);
                    int id = resources.getIdentifier("tomorrow", "string", pkg);
                    if (id != 0) prefix = resources.getString(id);
                } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
                    // Localized fallback for firmware without the Settings package.
                }
            }
            String time = end(start, minutes, prefix);
            return Settings.System.putInt(resolver, MENU, position)
                    && Settings.System.putString(resolver, END, time)
                    && Settings.System.getInt(resolver, MENU, -1) == position
                    && time.equals(Settings.System.getString(resolver, END));
        } catch (RuntimeException unavailable) {
            // The timer already started. Keep the stop control available.
            return false;
        }
    }
}
