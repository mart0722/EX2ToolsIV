package com.ex2tools.iv.widgets;

import android.content.Context;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Один каталог описаний виджетов: ключ, подпись, layout и размер.
 *
 * Задача — убрать размазанные по коду switch'и. Когда появится новый дизайн,
 * здесь меняются только layout'ы и размеры, логика остаётся прежней.
 */
public final class WidgetCatalog {

    public static final class Entry {
        public final String key;
        public final int labelRes;
        public final int layoutRes;
        public final int widthDp;
        public final int heightDp;
        public final int defaultX;
        public final int defaultY;

        Entry(String key, int labelRes, int layoutRes,
              int widthDp, int heightDp, int defaultX, int defaultY) {
            this.key = key;
            this.labelRes = labelRes;
            this.layoutRes = layoutRes;
            this.widthDp = widthDp;
            this.heightDp = heightDp;
            this.defaultX = defaultX;
            this.defaultY = defaultY;
        }
    }

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();

    static {
        add(WidgetsCommon.SIZE_CLOCK_LARGE, R.string.widget_name_clock_large,
                R.layout.widget_clock_large_overlay, 288, 192, 40, 170);
        add(WidgetsCommon.SIZE_OUTSIDE_TEMP, R.string.widget_name_outside_temp,
                R.layout.widget_outside_temp, 96, 96, 360, 170);
        add(WidgetsCommon.SIZE_OUTSIDE_TEMP_WIDE, R.string.widget_name_outside_temp_wide,
                R.layout.widget_outside_temp_wide, 192, 96, 360, 275);
        add(WidgetsCommon.SIZE_CLOCK, R.string.widgets_size_clock,
                R.layout.widget_clock_overlay, 240, 120, 40, 40);
        add(WidgetsCommon.SIZE_SPEED, R.string.widgets_size_speed,
                R.layout.widget_speed, 240, 240, 40, 160);
        add(WidgetsCommon.SIZE_DRIVE_REGEN, R.string.widgets_size_drive_regen,
                R.layout.widget_drive_regen, 420, 220, 40, 40);
        add(WidgetsCommon.SIZE_DRIVE_MODE, R.string.widgets_size_drive_mode,
                R.layout.widget_drive_mode_vertical, 180, 240, 40, 420);
        add(WidgetsCommon.SIZE_REGEN, R.string.widgets_size_regen,
                R.layout.widget_regen_vertical, 180, 240, 240, 420);
        add(WidgetsCommon.SIZE_FAN, R.string.widgets_size_fan,
                R.layout.widget_fan_speed, 240, 150, 40, 40);
        add(WidgetsCommon.SIZE_TEMP, R.string.widgets_size_temp,
                R.layout.widget_temperature, 260, 150, 300, 40);
        add(WidgetsCommon.SIZE_VENT, R.string.widgets_size_vent,
                R.layout.widget_hvac_direction, 420, 150, 40, 280);
        add(WidgetsCommon.SIZE_VENT_FAN, R.string.widgets_size_vent_fan,
                R.layout.widget_hvac_direction_fan, 420, 260, 40, 520);
        add(WidgetsCommon.SIZE_HEATING, R.string.widgets_size_heating,
                R.layout.widget_heating_test, 420, 260, 480, 520);
        add(WidgetsCommon.SIZE_RECIRC, R.string.widget_name_recirc,
                R.layout.widget_recirc, 96, 96, 660, 310);
        add(WidgetsCommon.SIZE_WHEEL_HEAT, R.string.widget_name_wheel_heat,
                R.layout.widget_wheel_heat, 96, 96, 560, 310);
        add(WidgetsCommon.SIZE_WINDSHIELD_HEAT, R.string.widget_name_windshield_heat,
                R.layout.widget_windshield_heat, 160, 100, 480, 420);
        add(WidgetsCommon.SIZE_BATTERY_RANGE, R.string.widgets_size_battery_range,
                R.layout.widget_battery_range, 300, 96, 40, 700);
        add(WidgetsCommon.SIZE_REAL_RANGE, R.string.widget_name_real_range,
                R.layout.widget_real_range, 192, 96, 470, 170);
        add(WidgetsCommon.SIZE_CPU, R.string.widget_name_cpu,
                R.layout.widget_cpu, 192, 96, 470, 275);
        add(WidgetsCommon.SIZE_VOLUME, R.string.widget_name_volume,
                R.layout.widget_volume, 300, 120, 40, 820);
        add(WidgetsCommon.SIZE_MUTE, R.string.widget_name_mute,
                R.layout.widget_mute, 160, 120, 360, 820);
        add(WidgetsCommon.SIZE_PLAYER, R.string.widget_name_player,
                R.layout.widget_player, 420, 150, 40, 960);
        add(WidgetsCommon.SIZE_WIPERS, R.string.widget_name_wipers,
                R.layout.widget_wipers, 127, 91, 650, 420);
        add(WidgetsCommon.SIZE_POWER_OFF, R.string.widget_name_power_off,
                R.layout.widget_power_off, 127, 91, 820, 420);
        add(WidgetsCommon.SIZE_LOCK, R.string.widgets_size_lock,
                R.layout.widget_lock, 160, 160, 360, 700);
        add(WidgetsCommon.SIZE_APPS, R.string.widgets_size_apps,
                R.layout.widget_apps, 84, 84, 560, 700);
        add(WidgetsCommon.SIZE_CLIMATE, R.string.climate_overlay,
                R.layout.widget_climate_control, 300, 160, 800, 40);
        add(WidgetsCommon.SIZE_PARKING, R.string.parking_widget_name,
                R.layout.widget_parking, 300, 160, 800, 240);
    }

    private static void add(String key, int labelRes, int layoutRes,
                            int widthDp, int heightDp, int x, int y) {
        ENTRIES.put(key, new Entry(key, labelRes, layoutRes, widthDp, heightDp, x, y));
    }

    public static Entry get(String key) {
        return ENTRIES.get(key);
    }

    public static List<String> keys() {
        return new ArrayList<>(ENTRIES.keySet());
    }

    public static int layout(String key) {
        Entry entry = ENTRIES.get(key);
        return entry == null ? R.layout.widget_drive_regen : entry.layoutRes;
    }

    public static int verticalLayout(String key) {
        return switch (key) {
            case WidgetsCommon.SIZE_FAN -> R.layout.widget_fan_speed_vertical;
            case WidgetsCommon.SIZE_TEMP -> R.layout.widget_temperature_vertical;
            case WidgetsCommon.SIZE_VENT -> R.layout.widget_hvac_direction_vertical;
            default -> 0;
        };
    }

    static int overlayLayout(Context c, String key) {
        int vertical = verticalLayout(key);
        return vertical != 0 && Prefs.overlayVertical(c, key) ? vertical : layout(key);
    }

    private WidgetCatalog() {
    }
}
