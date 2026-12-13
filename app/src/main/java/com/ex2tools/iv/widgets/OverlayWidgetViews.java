package com.ex2tools.iv.widgets;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.RangeModel;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.climate.Thermostat;
import com.ex2tools.iv.lock.LockActivity;
import com.ex2tools.iv.media.MediaSessionWatcher;
import com.ex2tools.iv.service.ParkingClimateWidget;
import com.ex2tools.iv.voice.SystemControls;

import java.text.DecimalFormatSymbols;
import java.util.List;
import java.util.Locale;

/**
 * Normal views for the floating widgets. They intentionally mirror the
 * AppWidget renderer, but are inflated as regular Android views so the
 * overlay does not depend on RemoteViews/AppWidgetHost behaviour.
 */
final class OverlayWidgetViews {

    private static final int[] FAN_DOTS = {
            R.id.dot_fan_1, R.id.dot_fan_2, R.id.dot_fan_3, R.id.dot_fan_4,
            R.id.dot_fan_5, R.id.dot_fan_6, R.id.dot_fan_7
    };

    private static final int[] STANDARD_ICONS = {
            R.id.img_lock, R.id.img_drive_mode, R.id.img_regen_level,
            R.id.img_drive_eco, R.id.img_drive_comfort, R.id.img_drive_sport,
            R.id.img_regen_low, R.id.img_regen_mid, R.id.img_regen_high,
            R.id.img_fan_title, R.id.img_temp_title, R.id.img_vent_title, R.id.img_heating_title
    };

    private OverlayWidgetViews() {
    }

    /**
     * scale — коэффициент размера оверлея. Меняем плотность контекста, чтобы
     * вместе с карточкой увеличивались иконки, отступы и текст.
     */
    static View create(Context c, String key, float scale, int width, int height) {
        boolean apps = WidgetsCommon.SIZE_APPS.equals(key);
        Context theme = themeContext(c, apps && !WidgetAppearance.usesGlass(c) ? 1f : scale);
        View root = LayoutInflater.from(theme).inflate(layout(c, key), null);
        Prefs.OverlayCells format = Prefs.overlayCells(c, key);
        if (format != Prefs.OverlayCells.DEFAULT) {
            FullCellWidget.arrange((android.widget.FrameLayout) root, key, format, width, height);
        } else if (!WidgetAppearance.usesGlass(c)) {
            scaleStandardIcons(root);
        }
        visibility(root, R.id.widget_vent_fan_row, WidgetsCommon.SIZE_VENT_FAN.equals(key)
                ? View.VISIBLE : View.GONE);
        if (apps) {
            bindApps(root, width, height);
        } else {
            bindClicks(c, root, key);
        }
        return root;
    }

    private static void scaleStandardIcons(View root) {
        float scale = Prefs.glassWidgetIconSizePct(root.getContext()) / 100f;
        if (scale == 1f) return;
        for (int id : STANDARD_ICONS) {
            ImageView icon = root.findViewById(id);
            if (icon == null) continue;
            ViewGroup.LayoutParams size = icon.getLayoutParams();
            size.width = Math.round(size.width * scale);
            size.height = Math.round(size.height * scale);
            icon.setLayoutParams(size);
        }
    }

    static void update(View root, String key, int width) {
        Context c = root.getContext();
        View bg = root.findViewById(R.id.widget_bg_layer);
        if (bg != null) bg.setBackground(OverlayBackground.create(c, key));
        int titleVisibility = Prefs.widgetTitles(c) ? View.VISIBLE : View.GONE;
        visibility(root, R.id.widget_title, titleVisibility);
        visibility(root, R.id.txt_vent_header, titleVisibility);
        visibility(root, R.id.txt_drive_header, titleVisibility);
        visibility(root, R.id.txt_regen_header, titleVisibility);
        visibility(root, R.id.tv_fan_label, titleVisibility);
        visibility(root, R.id.tv_temp_label, titleVisibility);

        switch (key) {
            case WidgetsCommon.SIZE_DRIVE_REGEN:
                updateDriveRegen(c, root);
                break;
            case WidgetsCommon.SIZE_DRIVE_MODE:
                updateDrive(c, root);
                break;
            case WidgetsCommon.SIZE_REGEN:
                updateRegen(c, root);
                break;
            case WidgetsCommon.SIZE_FAN:
                updateFan(c, root);
                break;
            case WidgetsCommon.SIZE_TEMP:
                updateTemp(c, root);
                break;
            case WidgetsCommon.SIZE_VENT:
                if (root.findViewById(R.id.btn_vent_next) != null) updateVerticalVent(c, root);
                else updateVent(c, root);
                break;
            case WidgetsCommon.SIZE_VENT_FAN:
                updateVentFan(c, root);
                break;
            case WidgetsCommon.SIZE_WIPERS:
            case WidgetsCommon.SIZE_POWER_OFF:
                updateVehicleControl(c, root, key);
                break;
            case WidgetsCommon.SIZE_RECIRC:
                updateRecirc(c, root);
                break;
            case WidgetsCommon.SIZE_WHEEL_HEAT:
                updateWheelHeat(c, root);
                break;
            case WidgetsCommon.SIZE_WINDSHIELD_HEAT:
                updateWindshieldHeat(c, root);
                break;
            case WidgetsCommon.SIZE_HEATING:
                updateHeating(c, root);
                break;
            case WidgetsCommon.SIZE_BATTERY_RANGE:
                updateBatteryRange(c, root);
                break;
            case WidgetsCommon.SIZE_REAL_RANGE:
                visibility(root, R.id.widget_title, View.GONE);
                float rangeKm = RangeModel.estimateKm(c);
                text(root, R.id.tv_real_range, Float.isFinite(rangeKm)
                        ? c.getString(R.string.widget_real_range_overlay_km, Math.round(rangeKm))
                        : c.getString(R.string.widget_real_range_missing));
                break;
            case WidgetsCommon.SIZE_CPU:
                CpuTelemetry.Reading cpu = CpuTelemetry.latest();
                text(root, R.id.tv_cpu_load,
                        WidgetsRenderer.cpuValue(c, R.string.widget_cpu_load_value, cpu.loadPercent()));
                text(root, R.id.tv_cpu_temp,
                        WidgetsRenderer.cpuValue(c, R.string.widget_cpu_temp_value, cpu.temperatureCelsius()));
                break;
            case WidgetsCommon.SIZE_VOLUME:
                updateVolume(c, root);
                break;
            case WidgetsCommon.SIZE_MUTE:
                updateMute(c, root);
                break;
            case WidgetsCommon.SIZE_PLAYER:
                updatePlayer(c, root);
                break;
            case WidgetsCommon.SIZE_APPS:
                // Built once in create(); the selection only changes on restart.
                break;
            case WidgetsCommon.SIZE_LOCK:
                if (WidgetAppearance.usesGlass(c)) {
                    ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, key);
                    root.findViewById(R.id.widget_button_bg_layer)
                            .setBackgroundResource(icons.standaloneButtonBackground(R.id.lock_body, false, false));
                    icons.lockGlyph();
                }
                break;
            case WidgetsCommon.SIZE_CLIMATE:
                updateClimate(c, root);
                break;
            case WidgetsCommon.SIZE_PARKING:
                updateParking(root);
                break;
            case WidgetsCommon.SIZE_CLOCK:
            case WidgetsCommon.SIZE_CLOCK_LARGE:
                updateClock(c, root, WidgetsCommon.SIZE_CLOCK_LARGE.equals(key), width);
                break;
            case WidgetsCommon.SIZE_OUTSIDE_TEMP:
            case WidgetsCommon.SIZE_OUTSIDE_TEMP_WIDE:
                ClimateWidgetIcons.forOverlay(c, root, key).outsideTemperature();
                text(root, R.id.tv_outside_temp,
                        WidgetsCommon.outsideTemperatureText(c, Telemetry.outsideTemp(c)));
                break;
            default:
                break;
        }
    }

    static Context themeContext(Context c) {
        return themeContext(c, 1f);
    }

    static Context themeContext(Context c, float scale) {
        try {
            int mode = Prefs.themeMode(c);
            Configuration cfg = new Configuration(c.getResources().getConfiguration());
            int night;
            if (mode == 1) {
                night = Configuration.UI_MODE_NIGHT_NO;
            } else if (mode == 2) {
                night = Configuration.UI_MODE_NIGHT_YES;
            } else {
                night = cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK;
            }
            cfg.uiMode = (cfg.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            if (scale > 1.02f || scale < 0.98f) {
                int baseDpi = cfg.densityDpi > 0
                        ? cfg.densityDpi
                        : c.getResources().getDisplayMetrics().densityDpi;
                cfg.densityDpi = Math.max(72, Math.round(baseDpi * scale));
            }
            return c.createConfigurationContext(cfg);
        } catch (Throwable ignored) {
            return c;
        }
    }

    private static void visibility(View root, int id, int visibility) {
        View view = root.findViewById(id);
        if (view != null) view.setVisibility(visibility);
    }

    private static int layout(Context c, String key) {
        if (Prefs.overlayCells(c, key) != Prefs.OverlayCells.DEFAULT) {
            return WidgetsCommon.SIZE_HEATING.equals(key) ? R.layout.widget_heating_single_row
                    : R.layout.widget_hvac_direction;
        }
        if (WidgetsCommon.SIZE_HEATING.equals(key) && Prefs.heatingSingleRow(c)) {
            return WidgetGrid.layout(c, R.layout.widget_heating_single_row);
        }
        return WidgetGrid.layout(c, WidgetCatalog.overlayLayout(c, key));
    }

    private static void bindClicks(Context c, View root, String key) {
        switch (key) {
            case WidgetsCommon.SIZE_DRIVE_REGEN:
                click(c, root, R.id.chip_drive_eco, WidgetsCommon.DRIVE_ECO);
                click(c, root, R.id.chip_drive_comfort, WidgetsCommon.DRIVE_COMFORT);
                click(c, root, R.id.chip_drive_sport, WidgetsCommon.DRIVE_SPORT);
                click(c, root, R.id.chip_regen_low, WidgetsCommon.REGEN_LOW);
                click(c, root, R.id.chip_regen_mid, WidgetsCommon.REGEN_MID);
                click(c, root, R.id.chip_regen_high, WidgetsCommon.REGEN_HIGH);
                break;
            case WidgetsCommon.SIZE_DRIVE_MODE:
                click(c, root, R.id.btn_drive_next, WidgetsCommon.DRIVE_NEXT);
                click(c, root, R.id.btn_drive_prev, WidgetsCommon.DRIVE_PREV);
                break;
            case WidgetsCommon.SIZE_REGEN:
                click(c, root, R.id.btn_regen_next, WidgetsCommon.REGEN_NEXT);
                click(c, root, R.id.btn_regen_prev, WidgetsCommon.REGEN_PREV);
                break;
            case WidgetsCommon.SIZE_FAN:
                click(c, root, R.id.btn_fan_minus, WidgetsCommon.FAN_MINUS);
                click(c, root, R.id.btn_fan_plus, WidgetsCommon.FAN_PLUS);
                break;
            case WidgetsCommon.SIZE_VOLUME:
                click(c, root, R.id.btn_volume_minus, WidgetsCommon.VOLUME_MINUS);
                click(c, root, R.id.btn_volume_plus, WidgetsCommon.VOLUME_PLUS);
                break;
            case WidgetsCommon.SIZE_MUTE:
                click(c, root, R.id.chip_mute, WidgetsCommon.VOLUME_MUTE_TOGGLE);
                break;
            case WidgetsCommon.SIZE_PLAYER:
                clickPlayer(root);
                break;
            case WidgetsCommon.SIZE_TEMP:
                click(c, root, R.id.btn_temp_minus, WidgetsCommon.TEMP_MINUS);
                click(c, root, R.id.btn_temp_plus, WidgetsCommon.TEMP_PLUS);
                break;
            case WidgetsCommon.SIZE_VENT:
                if (root.findViewById(R.id.btn_vent_next) != null) {
                    click(c, root, R.id.btn_vent_next, WidgetsCommon.VENT_NEXT);
                    click(c, root, R.id.btn_vent_prev, WidgetsCommon.VENT_PREV);
                    click(c, root, R.id.chip_recirc_v, WidgetsCommon.RECIRC_TOGGLE);
                    break;
                }
                click(c, root, R.id.chip_vent_face, WidgetsCommon.VENT_FACE);
                click(c, root, R.id.chip_vent_floor, WidgetsCommon.VENT_FLOOR);
                click(c, root, R.id.chip_vent_windshield, WidgetsCommon.VENT_WINDSHIELD);
                click(c, root, R.id.chip_vent_face_floor, WidgetsCommon.VENT_FACE_FLOOR);
                click(c, root, R.id.chip_vent_floor_windshield, WidgetsCommon.VENT_FLOOR_WINDSHIELD);
                click(c, root, R.id.chip_recirc, WidgetsCommon.RECIRC_TOGGLE);
                break;
            case WidgetsCommon.SIZE_VENT_FAN:
                click(c, root, R.id.chip_vent_face, WidgetsCommon.VENT_FACE);
                click(c, root, R.id.chip_vent_floor, WidgetsCommon.VENT_FLOOR);
                click(c, root, R.id.chip_vent_windshield, WidgetsCommon.VENT_WINDSHIELD);
                click(c, root, R.id.chip_vent_face_floor, WidgetsCommon.VENT_FACE_FLOOR);
                click(c, root, R.id.chip_vent_floor_windshield, WidgetsCommon.VENT_FLOOR_WINDSHIELD);
                click(c, root, R.id.chip_recirc, WidgetsCommon.RECIRC_TOGGLE);
                click(c, root, R.id.btn_fan_minus, WidgetsCommon.FAN_MINUS);
                click(c, root, R.id.btn_fan_plus, WidgetsCommon.FAN_PLUS);
                break;
            case WidgetsCommon.SIZE_WINDSHIELD_HEAT:
                click(c, root, R.id.chip_windshield_heat, WidgetsCommon.WINDSHIELD_HEAT_TOGGLE);
                break;
            case WidgetsCommon.SIZE_RECIRC:
                click(c, root, R.id.chip_recirc, WidgetsCommon.RECIRC_TOGGLE);
                break;
            case WidgetsCommon.SIZE_WHEEL_HEAT:
                click(c, root, R.id.chip_wheel_heat, WidgetsCommon.WHEEL_HEAT_TOGGLE);
                break;
            case WidgetsCommon.SIZE_HEATING:
                click(c, root, R.id.chip_front_max_defrost, WidgetsCommon.FRONT_MAX_DEFROST_TOGGLE);
                click(c, root, R.id.chip_wheel_heat, WidgetsCommon.WHEEL_HEAT_TOGGLE);
                click(c, root, R.id.chip_front_rear_defrost, WidgetsCommon.REAR_DEFROST_TOGGLE);
                click(c, root, R.id.chip_windshield_heat, WidgetsCommon.WINDSHIELD_HEAT_TOGGLE);
                seatHeatClicks(c, root, R.id.chip_seat_heat_driver,
                        WidgetsCommon.SEAT_DRIVER_CYCLE, WidgetsCommon.SEAT_DRIVER_TOGGLE_MAX);
                seatHeatClicks(c, root, R.id.chip_seat_heat_passenger,
                        WidgetsCommon.SEAT_PASSENGER_CYCLE, WidgetsCommon.SEAT_PASSENGER_TOGGLE_MAX);
                break;
            case WidgetsCommon.SIZE_WIPERS:
                click(c, root, R.id.chip_wipers, WidgetsCommon.WIPERS_TOGGLE);
                break;
            case WidgetsCommon.SIZE_POWER_OFF:
                root.findViewById(R.id.chip_power_off).setOnClickListener(v ->
                        c.startActivity(VehiclePowerOffActivity.widgetIntent(c)));
                break;
            case WidgetsCommon.SIZE_LOCK:
                View lock = root.findViewById(R.id.lock_body);
                if (lock == null) lock = root;
                lock.setOnClickListener(v -> openLock(c));
                break;
            case WidgetsCommon.SIZE_CLIMATE:
                click(c, root, R.id.wg_climate_minus, WidgetsCommon.CLIMATE_TARGET_MINUS);
                click(c, root, R.id.wg_climate_plus, WidgetsCommon.CLIMATE_TARGET_PLUS);
                click(c, root, R.id.wg_climate_status, WidgetsCommon.CLIMATE_TOGGLE);
                break;
            case WidgetsCommon.SIZE_PARKING:
                root.findViewById(R.id.parking_stop).setOnClickListener(v -> ParkingClimateWidget.stop(c));
                root.findViewById(R.id.parking_30).setOnClickListener(v -> ParkingClimateWidget.select(c, 30));
                root.findViewById(R.id.parking_60).setOnClickListener(v -> ParkingClimateWidget.select(c, 60));
                root.findViewById(R.id.parking_120).setOnClickListener(v -> ParkingClimateWidget.select(c, 120));
                break;
            default:
                break;
        }
    }

    private static void bindApps(View root, int width, int height) {
        Context c = root.getContext();
        View containerView = root.findViewById(R.id.apps_container);
        if (!(containerView instanceof LinearLayout)) return;
        LinearLayout container = (LinearLayout) containerView;
        container.removeAllViews();
        List<String> packages = AppsOverlay.validSelected(c);
        if (packages.isEmpty()) return;

        int count = packages.size();
        int columns = AppsOverlay.columns(c, count);
        boolean glass = WidgetAppearance.usesGlass(c);
        float scale = glass ? 1f : Prefs.overlaySizePct(c, WidgetsCommon.SIZE_APPS) / 100f;
        int horizontalInset = glass ? c.getResources().getDimensionPixelSize(R.dimen.wg_glass_inset)
                : dp(c, Math.round(AppsOverlay.PADDING_DP * scale));
        int verticalInset = glass ? c.getResources().getDimensionPixelSize(R.dimen.wg_glass_compact_inset)
                : horizontalInset;
        int horizontalGap = glass ? dp(c, 4) : dp(c, Math.round(AppsOverlay.GAP_DP * scale));
        int verticalGap = glass ? c.getResources().getDimensionPixelSize(R.dimen.wg_glass_control_gap)
                : horizontalGap;
        int cellWidth = dp(c, Math.round(AppsOverlay.CELL_DP * scale));
        int cellHeight = cellWidth;
        if (glass) {
            int rows = (count + columns - 1) / columns;
            int availableWidth = width - 2 * horizontalInset - (columns - 1) * horizontalGap;
            int availableHeight = height - 2 * verticalInset - (rows - 1) * verticalGap;
            cellWidth = Math.max(1, availableWidth / columns);
            cellHeight = Math.max(1, availableHeight / rows);
        }
        float iconScale = scale * Prefs.glassWidgetIconSizePct(c) / 100f;
        int desiredIconSize = dp(c, Math.round((glass ? ClimateWidgetIcons.ACTION_ICON_DP
                : AppsOverlay.ICON_DP) * iconScale));
        int iconSize = Math.min(desiredIconSize, Math.min(cellWidth, cellHeight));
        int corner = dp(c, Math.round(AppsOverlay.CORNER_DP * scale));
        container.setPadding(horizontalInset, verticalInset, horizontalInset, verticalInset);
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                if (i > 0) rowParams.topMargin = verticalGap;
                container.addView(row, rowParams);
            }
            ImageView icon = appIcon(c, packages.get(i), cellWidth, cellHeight, iconSize, corner);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(cellWidth, cellHeight);
            if (i % columns != 0) iconParams.setMarginStart(horizontalGap);
            if (row != null) row.addView(icon, iconParams);
        }
    }

    private static ImageView appIcon(Context c, String pkg, int width, int height, int iconPx, int cornerPx) {
        ImageView icon = new ImageView(c);
        Drawable drawable = AppsOverlay.icon(c, pkg);
        if (drawable != null) {
            icon.setImageDrawable(drawable);
        } else {
            icon.setImageResource(R.drawable.ic_apps);
        }
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setContentDescription(AppsOverlay.label(c, pkg));
        int horizontalSpace = width - iconPx;
        int verticalSpace = height - iconPx;
        icon.setPadding(horizontalSpace / 2, verticalSpace / 2,
                (horizontalSpace + 1) / 2, (verticalSpace + 1) / 2);

        if (WidgetAppearance.usesGlass(c)) {
            icon.setBackgroundResource(WidgetAppearance.buttonBackground(c, R.drawable.bg_wg_climate_glass));
        } else {
            GradientDrawable shape = new GradientDrawable();
            shape.setCornerRadius(cornerPx);
            shape.setColor(Color.TRANSPARENT);
            icon.setBackground(shape);
        }
        icon.setClipToOutline(true);
        icon.setOnClickListener(v -> AppsOverlay.launch(c, pkg));
        return icon;
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    private static void updateDriveRegen(Context c, View root) {
        Integer drive = WidgetsCommon.readDrive();
        Integer regen = WidgetsCommon.readRegen();
        if (WidgetAppearance.usesGlass(c)) {
            ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_DRIVE_REGEN).driveAndRegen();
        }
        text(root, R.id.txt_drive_header, c.getString(R.string.wg_drive_header));
        text(root, R.id.txt_regen_header, c.getString(R.string.wg_regen_header));
        chip(c, root, R.id.chip_drive_eco, R.id.txt_drive_eco, R.string.wg_drive_eco,
                drive != null && drive == CarProps.DRIVE_ECO,
                WidgetAppearance.ACCENT_GREEN);
        chip(c, root, R.id.chip_drive_comfort, R.id.txt_drive_comfort, R.string.wg_drive_comfort,
                drive != null && drive == CarProps.DRIVE_COMFORT,
                WidgetAppearance.ACCENT_BLUE);
        chip(c, root, R.id.chip_drive_sport, R.id.txt_drive_sport, R.string.wg_drive_sport,
                drive != null && drive == CarProps.DRIVE_SPORT,
                WidgetAppearance.ACCENT_RED);
        regenChip(c, root, R.id.img_regen_low, R.id.chip_regen_low, R.id.txt_regen_low,
                R.string.wg_regen_low, regen != null && regen == CarProps.REGEN_WEAK,
                WidgetAppearance.ACCENT_GREEN);
        regenChip(c, root, R.id.img_regen_mid, R.id.chip_regen_mid, R.id.txt_regen_mid,
                R.string.wg_regen_mid, regen != null && regen == CarProps.REGEN_MEDIUM,
                WidgetAppearance.ACCENT_BLUE);
        regenChip(c, root, R.id.img_regen_high, R.id.chip_regen_high, R.id.txt_regen_high,
                R.string.wg_regen_high, regen != null && regen == CarProps.REGEN_STRONG,
                WidgetAppearance.ACCENT_RED);
    }

    private static void updateDrive(Context c, View root) {
        controls(c, root, WidgetsCommon.SIZE_DRIVE_MODE, R.drawable.bg_wg_round,
                R.id.btn_drive_next, R.id.btn_drive_prev);
        Integer read = WidgetsCommon.readDrive();
        int drive = read == null ? 0 : read;
        int icon;
        int label;
        if (drive == CarProps.DRIVE_ECO) {
            icon = R.drawable.wg_ic_drive_eco;
            label = R.string.wg_drive_eco;
        } else if (drive == CarProps.DRIVE_SPORT) {
            icon = R.drawable.wg_ic_drive_sport;
            label = R.string.wg_drive_sport;
        } else {
            icon = R.drawable.wg_ic_drive_comfort;
            label = R.string.wg_drive_comfort;
        }
        if (WidgetAppearance.usesGlass(c)) {
            ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_DRIVE_MODE);
            icons.chromeGlyph(R.id.img_drive_mode, icon, ClimateWidgetIcons.ACTION_ICON_DP);
            climateCaption(root, icons, R.id.img_drive_mode, root.findViewById(R.id.tv_drive_mode_label),
                    c.getString(label));
        } else {
            image(root, R.id.img_drive_mode, icon);
            text(root, R.id.tv_drive_mode_label, c.getString(label));
        }
        text(root, R.id.widget_title, c.getString(R.string.wg_footer_drive));
    }

    private static void updateRegen(Context c, View root) {
        controls(c, root, WidgetsCommon.SIZE_REGEN, R.drawable.bg_wg_round,
                R.id.btn_regen_next, R.id.btn_regen_prev);
        Integer read = WidgetsCommon.readRegen();
        int regen = read == null ? 0 : read;
        int icon;
        int label;
        if (regen == CarProps.REGEN_WEAK) {
            icon = R.drawable.wg_ic_regen_low;
            label = R.string.wg_regen_low;
        } else if (regen == CarProps.REGEN_STRONG) {
            icon = R.drawable.wg_ic_regen_high;
            label = R.string.wg_regen_high;
        } else {
            icon = R.drawable.wg_ic_regen_mid;
            label = R.string.wg_regen_mid;
        }
        if (WidgetAppearance.usesGlass(c)) {
            ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_REGEN);
            icons.regen(R.id.img_regen_level,
                    regen == CarProps.REGEN_WEAK ? 1 : regen == CarProps.REGEN_STRONG ? 3 : 2);
            climateCaption(root, icons, R.id.img_regen_level, root.findViewById(R.id.tv_regen_level_label),
                    c.getString(label));
        } else {
            image(root, R.id.img_regen_level, icon);
            text(root, R.id.tv_regen_level_label, c.getString(label));
        }
        text(root, R.id.widget_title, c.getString(R.string.wg_footer_regen));
    }

    private static void updateFan(Context c, View root) {
        if (WidgetAppearance.usesGlass(c)) {
            ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_FAN)
                    .chromeGlyph(R.id.img_fan_title, R.drawable.wg_ic_fan, 20);
        }
        controls(c, root, WidgetsCommon.SIZE_FAN, R.drawable.bg_wg_round,
                R.id.btn_fan_minus, R.id.btn_fan_plus);
        Integer fan = WidgetsCommon.readFan();
        text(root, R.id.tv_fan_value, fan == null ? "—" : String.valueOf(fan));
        text(root, R.id.tv_fan_label, c.getString(R.string.wg_fan));
        for (int i = 0; i < FAN_DOTS.length; i++) {
            View dot = root.findViewById(FAN_DOTS[i]);
            if (dot != null) {
                dot.setBackgroundResource(fan != null && i < fan
                        ? R.drawable.bg_wg_dot_on : R.drawable.bg_wg_dot_off);
            }
        }
    }

    private static void updateTemp(Context c, View root) {
        if (WidgetAppearance.usesGlass(c)) {
            ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_TEMP)
                    .chromeGlyph(R.id.img_temp_title, R.drawable.wg_ic_temp, 20);
        }
        controls(c, root, WidgetsCommon.SIZE_TEMP, R.drawable.bg_wg_round,
                R.id.btn_temp_minus, R.id.btn_temp_plus);
        Float temp = WidgetsCommon.readTemp(c);
        text(root, R.id.tv_temp_value, temp == null ? "—" : String.valueOf(Math.round(temp)));
        text(root, R.id.tv_temp_unit, "\u00B0C");
        text(root, R.id.tv_temp_label, c.getString(R.string.wg_temp));
        View bar = root.findViewById(R.id.temp_bar);
        if (bar instanceof ProgressBar && temp != null) {
            int progress = Math.max(0, Math.min(15, Math.round(temp) - 17));
            ((ProgressBar) bar).setProgress(progress);
        }
    }

    private static void updateVolume(Context c, View root) {
        controls(c, root, WidgetsCommon.SIZE_VOLUME, R.drawable.bg_wg_round,
                R.id.btn_volume_minus, R.id.btn_volume_plus);
        int percent = SystemControls.volumePercent(c);
        text(root, R.id.tv_volume_value,
                c.getString(R.string.widget_volume_value, Math.max(0, Math.min(100, percent))));
        text(root, R.id.widget_title, c.getString(R.string.widget_name_volume));
    }

    private static void updateMute(Context c, View root) {
        boolean muted = SystemControls.isMuted(c);
        Context theme = themeContext(c);
        View chip = root.findViewById(R.id.chip_mute);
        if (chip != null) {
            chip.setBackgroundResource(WidgetAppearance.chipBackground(theme,
                    Prefs.widgetBgOpacity(c) < 10, muted, WidgetAppearance.ACCENT_RED));
        }
        View image = root.findViewById(R.id.img_mute);
        if (image instanceof ImageView) {
            ((ImageView) image).setImageResource(muted
                    ? R.drawable.ic_widget_volume_mute : R.drawable.ic_widget_volume);
            ((ImageView) image).setColorFilter(theme.getColor(R.color.wg_text));
        }
        View label = root.findViewById(R.id.txt_mute);
        if (label instanceof TextView) {
            ((TextView) label).setText(c.getString(muted
                    ? R.string.wg_mute_off : R.string.wg_mute_on));
            ((TextView) label).setTextColor(WidgetAppearance.chipTextColor(theme, muted,
                    WidgetAppearance.ACCENT_RED));
        }
    }

    private static void updatePlayer(Context c, View root) {
        MediaSessionWatcher.Snapshot media = MediaSessionWatcher.snapshot();
        TextView title = root.findViewById(R.id.tv_player_title);
        if (title != null) {
            String text = media.title;
            if (text.isEmpty() && media.hasSession) {
                text = playerSourceLabel(c, media.packageName);
            }
            if (text.isEmpty()) text = c.getString(R.string.widget_player_none);
            title.setText(text);
        }
        TextView artist = root.findViewById(R.id.tv_player_artist);
        if (artist != null) {
            String text = !media.artist.isEmpty() ? media.artist : media.album;
            artist.setText(text);
            artist.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
        }
        int control = WidgetAppearance.controlBackground(c,
                OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_PLAYER),
                R.drawable.bg_wg_round);
        int tint = c.getColor(R.color.wg_text);
        ImageView art = root.findViewById(R.id.img_player_art);
        if (art != null) {
            Bitmap bitmap = media.artwork;
            art.setBackgroundResource(control);
            if (bitmap != null) {
                art.setPadding(0, 0, 0, 0);
                art.clearColorFilter();
                art.setImageBitmap(bitmap);
            } else {
                int inset = dp(c, 12);
                art.setPadding(inset, inset, inset, inset);
                art.setColorFilter(tint);
                art.setImageResource(R.drawable.ic_widget_player);
            }
        }
        ImageView prev = root.findViewById(R.id.btn_player_prev);
        if (prev != null) {
            prev.setBackgroundResource(control);
            prev.setColorFilter(tint);
        }
        ImageView play = root.findViewById(R.id.btn_player_play);
        if (play != null) {
            play.setBackgroundResource(control);
            play.setColorFilter(tint);
            play.setImageResource(media.playing
                    ? R.drawable.wg_ic_media_pause : R.drawable.wg_ic_media_play);
            play.setContentDescription(c.getString(media.playing
                    ? R.string.widget_player_pause : R.string.widget_player_play));
        }
        ImageView next = root.findViewById(R.id.btn_player_next);
        if (next != null) {
            next.setBackgroundResource(control);
            next.setColorFilter(tint);
        }
    }

    private static String playerSourceLabel(Context c, String packageName) {
        if (packageName == null || packageName.isEmpty()) return "";
        try {
            android.content.pm.PackageManager pm = c.getPackageManager();
            android.content.pm.ApplicationInfo info = pm.getApplicationInfo(packageName, 0);
            CharSequence label = pm.getApplicationLabel(info);
            return label == null ? "" : label.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private static void clickPlayer(View root) {
        View prev = root.findViewById(R.id.btn_player_prev);
        if (prev != null) prev.setOnClickListener(v -> MediaSessionWatcher.previous());
        View play = root.findViewById(R.id.btn_player_play);
        if (play != null) play.setOnClickListener(v -> MediaSessionWatcher.togglePlayPause());
        View next = root.findViewById(R.id.btn_player_next);
        if (next != null) next.setOnClickListener(v -> MediaSessionWatcher.next());
    }

    private static void updateVerticalVent(Context c, View root) {
        Integer vent = WidgetsCommon.readVent();
        int mode = vent == null ? 1 : vent;
        String key = WidgetsCommon.SIZE_VENT;
        boolean transparent = OverlayBackground.isTransparent(c, key);
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, key);
        icons.vent(R.id.img_vent_mode, mode, vent != null);
        climateCaption(root, icons, R.id.chip_vent_current, root.findViewById(R.id.tv_vent_mode_label),
                icons.ventModeCaption(mode));
        root.findViewById(R.id.chip_vent_current).setBackgroundResource(icons.ventModeBackground(transparent, vent != null));
        text(root, R.id.widget_title, c.getString(R.string.wg_vent_short));
        controls(c, root, key, R.drawable.bg_wg_round, R.id.btn_vent_next, R.id.btn_vent_prev);
        icons.recirculation(R.id.img_recirc_v);
        visibility(root, R.id.chip_recirc_v, Prefs.showVentRecirc(c) ? View.VISIBLE : View.GONE);
        ventChip(icons, root, transparent, R.id.chip_recirc_v, R.id.txt_recirc_v,
                Boolean.TRUE.equals(WidgetsCommon.readRecirc()));
    }

    private static void updateVent(Context c, View root) {
        Integer vent = WidgetsCommon.readVent();
        Boolean recirc = WidgetsCommon.readRecirc();
        int mode = vent == null ? 1 : vent;
        text(root, R.id.txt_vent_header, c.getString(R.string.wg_vent_header));
        boolean directions = Prefs.ventDirectionButtons(c);
        boolean transparent = OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_VENT);
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_VENT);
        icons.ventButtons(vent == null ? 0 : vent, directions);
        root.findViewById(R.id.chip_vent_face_floor).setVisibility(directions ? View.GONE : View.VISIBLE);
        ventChip(icons, root, transparent, R.id.chip_vent_face_floor, R.id.txt_vent_face_floor, mode == 3);
        root.findViewById(R.id.chip_vent_floor_windshield).setVisibility(directions ? View.GONE : View.VISIBLE);
        ventChip(icons, root, transparent, R.id.chip_vent_floor_windshield, R.id.txt_vent_floor_windshield, mode == 6);
        ventChip(icons, root, transparent, R.id.chip_vent_face, R.id.txt_vent_face, directions ? (mode & 1) != 0 : mode == 1);
        ventChip(icons, root, transparent, R.id.chip_vent_floor, R.id.txt_vent_floor, directions ? (mode & 2) != 0 : mode == 2);
        ventChip(icons, root, transparent, R.id.chip_vent_windshield, R.id.txt_vent_windshield, directions ? (mode & 4) != 0 : mode == 4);
        visibility(root, R.id.chip_recirc, Prefs.showVentRecirc(c) ? View.VISIBLE : View.GONE);
        ventChip(icons, root, transparent, R.id.chip_recirc, R.id.txt_recirc, Boolean.TRUE.equals(recirc));
    }

    private static void updateVentFan(Context c, View root) {
        Integer vent = WidgetsCommon.readVent();
        Boolean recirc = WidgetsCommon.readRecirc();
        Integer fan = WidgetsCommon.readFan();
        int mode = vent == null ? 1 : vent;
        boolean directions = Prefs.ventDirectionButtons(c);
        boolean transparent = OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_VENT_FAN);
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_VENT_FAN);
        if (icons.usesOutline()) {
            text(root, R.id.txt_vent_header, c.getString(R.string.widgets_size_vent_fan));
        }
        icons.ventButtons(vent == null ? 0 : vent, directions);
        root.findViewById(R.id.chip_vent_face_floor).setVisibility(directions ? View.GONE : View.VISIBLE);
        ventChip(icons, root, transparent, R.id.chip_vent_face_floor, R.id.txt_vent_face_floor, mode == 3);
        root.findViewById(R.id.chip_vent_floor_windshield).setVisibility(directions ? View.GONE : View.VISIBLE);
        ventChip(icons, root, transparent, R.id.chip_vent_floor_windshield, R.id.txt_vent_floor_windshield, mode == 6);
        ventChip(icons, root, transparent, R.id.chip_vent_face, R.id.txt_vent_face, directions ? (mode & 1) != 0 : mode == 1);
        ventChip(icons, root, transparent, R.id.chip_vent_floor, R.id.txt_vent_floor, directions ? (mode & 2) != 0 : mode == 2);
        ventChip(icons, root, transparent, R.id.chip_vent_windshield, R.id.txt_vent_windshield, directions ? (mode & 4) != 0 : mode == 4);
        visibility(root, R.id.chip_recirc, Prefs.showVentRecirc(c) ? View.VISIBLE : View.GONE);
        ventChip(icons, root, transparent, R.id.chip_recirc, R.id.txt_recirc, Boolean.TRUE.equals(recirc));
        controls(c, root, WidgetsCommon.SIZE_VENT_FAN, R.drawable.bg_wg_round,
                R.id.btn_fan_minus, R.id.btn_fan_plus);
        text(root, R.id.tv_fan_value, fan == null ? "—" : String.valueOf(fan));
        for (int i = 0; i < FAN_DOTS.length; i++) {
            View dot = root.findViewById(FAN_DOTS[i]);
            if (dot != null) {
                dot.setBackgroundResource(fan != null && i < fan
                        ? R.drawable.bg_wg_dot_on : R.drawable.bg_wg_dot_off);
            }
        }
        View fanValue = root.findViewById(R.id.tv_fan_value);
        if (fanValue instanceof TextView) {
            ((TextView) fanValue).setTextColor(c.getColor(R.color.wg_text));
        }
    }

    private static void updateBatteryRange(Context c, View root) {
        Integer soc = WidgetsCommon.readSoc();
        float factory = WidgetsCommon.readRangeKm();
        float learned = com.ex2tools.iv.car.RangeModel.estimateKm(c);
        float display = Float.isNaN(learned) ? factory : learned;

        text(root, R.id.tv_battery_range_percent,
                soc == null ? "-"
                        : c.getString(R.string.widget_battery_range_percent, soc));
        if (soc == null) {
            text(root, R.id.tv_battery_range_energy, "-");
        } else {
            String energy = String.format(new java.util.Locale("ru"), "%.1f",
                    soc * com.ex2tools.iv.car.CarProps.CAPACITY_KWH / 100f);
            text(root, R.id.tv_battery_range_energy,
                    c.getString(R.string.widget_battery_range_energy, energy));
        }
        text(root, R.id.tv_battery_range_km,
                Float.isNaN(display) ? "-"
                        : c.getString(R.string.widget_battery_range_est,
                        String.valueOf(Math.round(display))));
        View bar = root.findViewById(R.id.pb_battery_range);
        if (bar instanceof android.widget.ProgressBar) {
            ((android.widget.ProgressBar) bar).setProgress(
                    soc == null ? 0 : Math.max(0, Math.min(100, soc)));
        }
    }

    private static void openLock(Context c) {
        try {
            Intent intent = new Intent(c, LockActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            c.startActivity(intent);
        } catch (Throwable t) {
            LogStore.add(c, "lock overlay open failed: " + t);
        }
    }

    private static void updateHeating(Context c, View root) {
        Boolean wheel = WidgetsCommon.readWheelHeat();
        Boolean rear = WidgetsCommon.readRearDefrost();
        Boolean windshield = WidgetsCommon.readWindshieldHeat();
        Integer seatDriver = WidgetsCommon.readSeatHeat(1);
        Integer seatPassenger = WidgetsCommon.readSeatHeat(4);

        text(root, R.id.txt_heat_header, c.getString(R.string.wg_heat_header));
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_HEATING);
        boolean singleRow = Prefs.heatingSingleRow(c);
        if (icons.usesOutline()) {
            icons.chromeGlyph(R.id.img_heating_title, R.drawable.wg_ic_heat, singleRow ? 14 : 20);
        }
        icons.heating(wheel, rear, windshield, seatDriver, seatPassenger);
        boolean showMaxAir = FullCellWidget.showMaxAir(c);
        visibility(root, R.id.chip_front_max_defrost, showMaxAir ? View.VISIBLE : View.GONE);
        if (showMaxAir) {
            boolean front = Boolean.TRUE.equals(WidgetsCommon.readFrontMaxDefrost());
            icons.frontMaxDefrost(front);
            toggle(c, root, icons, R.id.chip_front_max_defrost, R.id.txt_front_max_defrost,
                    front, c.getString(icons.frontAirLabel()));
        }
        toggle(c, root, icons, R.id.chip_wheel_heat, R.id.txt_wheel_heat,
                Boolean.TRUE.equals(wheel), WidgetsCommon.wheelHeatPending(c),
                c.getString(R.string.wg_heat_wheel));
        toggle(c, root, icons, R.id.chip_front_rear_defrost, R.id.txt_front_rear_defrost,
                Boolean.TRUE.equals(rear), c.getString(R.string.wg_heat_rear));
        toggle(c, root, icons, R.id.chip_windshield_heat, R.id.txt_windshield_heat,
                Boolean.TRUE.equals(windshield), c.getString(icons.electricWindshieldLabel()));
        seat(c, root, icons, R.id.chip_seat_heat_driver, R.id.txt_seat_heat_driver,
                seatDriver, c.getString(R.string.wg_heat_seat_driver), icons.usesOutline());
        seat(c, root, icons, R.id.chip_seat_heat_passenger, R.id.txt_seat_heat_passenger,
                seatPassenger, c.getString(R.string.wg_heat_seat_passenger), icons.usesOutline());
    }

    private static void updateVehicleControl(Context c, View root, String key) {
        boolean powerOff = WidgetsCommon.SIZE_POWER_OFF.equals(key);
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, key);
        icons.vehicleControl(powerOff);
        boolean active = !powerOff && WidgetsCommon.wiperServicePositionActive();
        int chip = powerOff ? R.id.chip_power_off : R.id.chip_wipers;
        int caption = powerOff ? R.id.txt_power_off : R.id.txt_wipers;
        int label = powerOff ? R.string.widget_name_power_off : R.string.widget_name_wipers;
        standaloneToggle(c, root, icons, chip, caption, active, false, c.getString(label));
    }

    private static void updateRecirc(Context c, View root) {
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_RECIRC);
        icons.recirculation(R.id.img_recirc);
        standaloneToggle(c, root, icons, R.id.chip_recirc, R.id.txt_recirc,
                Boolean.TRUE.equals(WidgetsCommon.readRecirc()), false,
                c.getString(R.string.widget_name_recirc));
    }

    private static void updateWheelHeat(Context c, View root) {
        Boolean state = WidgetsCommon.readWheelHeat();
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_WHEEL_HEAT);
        icons.wheelHeat(state);
        standaloneToggle(c, root, icons, R.id.chip_wheel_heat, R.id.txt_wheel_heat,
                Boolean.TRUE.equals(state), WidgetsCommon.wheelHeatPending(c),
                c.getString(R.string.widget_name_wheel_heat));
    }

    private static void updateWindshieldHeat(Context c, View root) {
        Boolean state = WidgetsCommon.readWindshieldHeat();
        ClimateWidgetIcons icons = ClimateWidgetIcons.forOverlay(c, root, WidgetsCommon.SIZE_WINDSHIELD_HEAT);
        icons.windshieldHeat(state);
        standaloneToggle(c, root, icons, R.id.chip_windshield_heat, R.id.txt_windshield_heat,
                Boolean.TRUE.equals(state), false, c.getString(R.string.widget_name_windshield_heat));
    }

    private static void updateClock(Context c, View root, boolean large, int width) {
        int color = Prefs.clockColor(c) == 1 ? android.graphics.Color.WHITE
                : Prefs.clockColor(c) == 2 ? android.graphics.Color.BLACK
                : c.getColor(R.color.clock_text);
        String dateText = ClockWidgetProvider.dateText();
        android.graphics.Typeface typeface = android.graphics.Typeface.create(
                Prefs.clockFont(c) == 1 ? "sans-serif-condensed" : "sans-serif-light",
                android.graphics.Typeface.NORMAL);
        SafeClockView time = root.findViewById(R.id.clockTime);
        ClockWidgetProvider.applyTimeFormat(time);
        time.setTextColor(color);
        time.setTypeface(typeface);
        float timeSize = large ? ClockWidgetProvider.LARGE_TIME_TEXT_SP : ClockWidgetProvider.TIME_TEXT_SP;
        if (Prefs.clockSeconds(c)) {
            fitClockSeconds(time, width, timeSize * (5f / 6f));
        } else {
            time.setTextSize(TypedValue.COMPLEX_UNIT_SP, timeSize);
        }
        if (root.findViewById(R.id.clockDate) instanceof TextView date) {
            date.setVisibility(Prefs.clockDate(c) ? View.VISIBLE : View.GONE);
            date.setText(dateText);
            date.setTextColor(color);
            date.setTypeface(android.graphics.Typeface.create(
                    Prefs.clockFont(c) == 1 ? "sans-serif-condensed" : "sans-serif",
                    android.graphics.Typeface.NORMAL));
            if (WidgetAppearance.usesGlass(c)) {
                date.setTextSize(TypedValue.COMPLEX_UNIT_SP, large
                        ? ClockWidgetProvider.LARGE_DATE_TEXT_SP : ClockWidgetProvider.GLASS_DATE_TEXT_SP);
                date.setMaxLines(1);
                date.setEllipsize(TextUtils.TruncateAt.END);
            }
        }
    }

    private static void fitClockSeconds(SafeClockView time, int width, float maxTextSp) {
        View content = (View) time.getParent();
        int available = width - content.getPaddingLeft() - content.getPaddingRight()
                - time.getCompoundPaddingLeft() - time.getCompoundPaddingRight();
        float maxTextPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, maxTextSp,
                time.getResources().getDisplayMetrics());
        Paint paint = new Paint(time.getPaint());
        paint.setTextSize(maxTextPx);

        // Reserve room for the widest digits so the text stays the same size as it ticks.
        char zero = DecimalFormatSymbols.getInstance().getZeroDigit();
        float digitWidth = 0f;
        for (int digit = 0; digit <= 9; digit++) {
            digitWidth = Math.max(digitWidth, paint.measureText(String.valueOf((char) (zero + digit))));
        }
        float timeWidth = digitWidth * 6 + paint.measureText(":") * 2;
        float scale = Math.min(1f, Math.max(1, available - 2) / timeWidth);
        time.setTextSize(TypedValue.COMPLEX_UNIT_PX, maxTextPx * scale);
    }

    private static void updateParking(View root) {
        int active = ParkingClimateWidget.activeMinutes();
        int pending = ParkingClimateWidget.pendingMinutes();
        updateParkingButton(root, R.id.parking_30, 30, active, pending);
        updateParkingButton(root, R.id.parking_60, 60, active, pending);
        updateParkingButton(root, R.id.parking_120, 120, active, pending);
        Context context = root.getContext();
        String status;
        if (pending != 0) {
            status = context.getString(pending == active ? R.string.parking_widget_stopping
                    : R.string.parking_widget_pending);
        } else if (active != 0) {
            int duration = switch (active) {
                case 30 -> R.string.parking_widget_30;
                case 60 -> R.string.parking_widget_60;
                default -> R.string.parking_widget_120;
            };
            status = context.getString(R.string.parking_widget_active, context.getText(duration));
        } else {
            status = context.getString(R.string.parking_widget_inactive);
        }
        boolean showStop = ParkingClimateWidget.showStop(active, pending);
        root.findViewById(R.id.parking_stop).setVisibility(showStop ? View.VISIBLE : View.GONE);
        TextView label = root.findViewById(R.id.parking_status);
        label.setGravity(showStop ? Gravity.START | Gravity.CENTER_VERTICAL : Gravity.END | Gravity.TOP);
        label.setText(status);
    }

    private static void updateParkingButton(View root, int id, int minutes, int active, int pending) {
        View button = root.findViewById(id);
        button.setEnabled(pending == 0);
        button.setSelected(minutes == active);
        button.setBackgroundResource(minutes == active ? R.drawable.bg_wg_parking_active
                : R.drawable.bg_wg_chip);
    }

    private static void updateClimate(Context c, View root) {
        controls(c, root, WidgetsCommon.SIZE_CLIMATE, R.drawable.bg_wg_chip,
                R.id.wg_climate_minus, R.id.wg_climate_plus);
        boolean enabled = Prefs.climateEnabled(c);
        float temp = Prefs.sensorTemp(c);
        long at = Prefs.sensorAt(c);
        boolean fresh = at > 0 && System.currentTimeMillis() - at <= Thermostat.STALE_MS;
        text(root, R.id.wg_climate_cabin_temp,
                Float.isNaN(temp) ? "--" : String.format(Locale.US, "%.1f°", temp));

        int humidity = Prefs.sensorHumidity(c);
        int battery = Prefs.sensorBattery(c);
        String humidityText = "--";
        if (humidity >= 0 && battery >= 0) {
            humidityText = humidity + "% · " + battery + "%";
        } else if (humidity >= 0) {
            humidityText = humidity + "%";
        }
        text(root, R.id.wg_climate_humidity, humidityText);
        text(root, R.id.wg_climate_target_value,
                String.format(Locale.US, "%.0f°", Prefs.climateTarget(c)));

        String status;
        if (!enabled) {
            status = c.getString(R.string.wg_climate_off);
        } else if (!fresh) {
            status = c.getString(R.string.wg_climate_wait);
        } else {
            status = c.getString(R.string.wg_climate_auto);
        }
        text(root, R.id.wg_climate_status, status);
        View statusView = root.findViewById(R.id.wg_climate_status);
        if (statusView instanceof TextView) {
            ((TextView) statusView).setTextColor(c.getColor(enabled && fresh
                    ? R.color.wg_text : R.color.wg_text2));
        }
    }

    private static void text(View root, int id, String value) {
        View v = root.findViewById(id);
        if (v instanceof TextView) ((TextView) v).setText(value);
    }

    private static void image(View root, int id, int res) {
        View v = root.findViewById(id);
        if (v instanceof ImageView) ((ImageView) v).setImageResource(res);
    }

    private static void regenChip(Context c, View root, int iconId, int chipId, int textId,
                                  int label, boolean active, int accent) {
        chip(c, root, chipId, textId, label, active, accent);
        ImageView icon = root.findViewById(iconId);
        icon.setColorFilter(WidgetAppearance.regenIconTint(c, active, accent));
        icon.setImageAlpha(WidgetAppearance.regenIconAlpha(active));
    }

    private static void chip(Context c, View root, int chipId, int textId, int label,
                             boolean active, int accent) {
        View chip = root.findViewById(chipId);
        chip.setBackgroundResource(WidgetAppearance.chipBackground(c,
                OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_DRIVE_REGEN), active, accent));
        TextView text = root.findViewById(textId);
        boolean showLabel = Prefs.climateIconLabels(c, WidgetsCommon.SIZE_DRIVE_REGEN);
        String caption = c.getString(label);
        text.setText(caption);
        text.setVisibility(showLabel ? View.VISIBLE : View.GONE);
        text.setTextColor(WidgetAppearance.chipTextColor(c, active, accent));
        chip.setContentDescription(showLabel ? null : caption);
    }

    private static void controls(Context c, View root, String key, int standard, int first, int second) {
        int background = WidgetAppearance.controlBackground(c,
                OverlayBackground.isTransparent(c, key), standard);
        TextView firstControl = root.findViewById(first);
        TextView secondControl = root.findViewById(second);
        firstControl.setBackgroundResource(background);
        secondControl.setBackgroundResource(background);
        int base = switch (key) {
            case WidgetsCommon.SIZE_CLIMATE -> 22;
            case WidgetsCommon.SIZE_FAN, WidgetsCommon.SIZE_TEMP, WidgetsCommon.SIZE_VENT_FAN -> 26;
            default -> 24;
        };
        float size = base * Prefs.glassWidgetIconSizePct(c) / 100f;
        firstControl.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        secondControl.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
    }

    private static void ventChip(ClimateWidgetIcons icons, View root, boolean transparent,
                                 int chipId, int textId, boolean active) {
        View chip = root.findViewById(chipId);
        chip.setBackgroundResource(icons.buttonBackground(transparent, active, false, true));
        if (root.findViewById(R.id.widget_vent_fan_row) != null) {
            int inset = dp(root.getContext(), 2);
            chip.setPadding(inset, 0, inset, inset);
        }
        TextView caption = root.findViewById(textId);
        climateCaption(root, icons, chipId, caption, icons.ventCaption(textId));
        caption.setTextColor(icons.buttonTextColor(active, true));
    }

    private static void toggle(Context c, View root, ClimateWidgetIcons icons, int chipId, int textId,
                               boolean active, String label) {
        toggle(c, root, icons, chipId, textId, active, false, label);
    }

    private static void toggle(Context c, View root, ClimateWidgetIcons icons, int chipId, int textId,
                               boolean active, boolean pending, String label) {
        toggle(c, root, icons, chipId, textId, active, pending, label,
                OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_HEATING));
    }

    private static void toggle(Context c, View root, ClimateWidgetIcons icons, int chipId, int textId,
                               boolean active, boolean pending, String label, boolean transparent) {
        boolean airflow = chipId == R.id.chip_front_max_defrost && icons.usesOutline();
        root.findViewById(chipId).setBackgroundResource(
                icons.buttonBackground(transparent, active, pending, airflow));
        toggleCaption(c, root, icons, chipId, textId, active, pending, label, airflow);
    }

    private static void standaloneToggle(Context c, View root, ClimateWidgetIcons icons,
                                         int chipId, int textId, boolean active, boolean pending,
                                         String label) {
        root.findViewById(R.id.widget_button_bg_layer)
                .setBackgroundResource(icons.standaloneButtonBackground(chipId, active, pending));
        toggleCaption(c, root, icons, chipId, textId, active, pending, label, false);
    }

    private static void toggleCaption(Context c, View root, ClimateWidgetIcons icons,
                                      int chipId, int textId, boolean active, boolean pending,
                                      String label, boolean airflow) {
        TextView caption = root.findViewById(textId);
        climateCaption(root, icons, chipId, caption, icons.caption(label));
        caption.setTextColor(pending && !active
                ? c.getColor(R.color.wg_blue_light)
                : icons.buttonTextColor(active, airflow));
    }

    private static void seat(Context c, View root, ClimateWidgetIcons icons, int chipId, int textId,
                             Integer level, String label, boolean outline) {
        boolean active = level != null && level > 0;
        boolean transparent = OverlayBackground.isTransparent(c, WidgetsCommon.SIZE_HEATING);
        root.findViewById(chipId).setBackgroundResource(
                icons.buttonBackground(transparent, active, false, false));
        String value = level == null ? "—" : String.valueOf(level);
        String labelWithLevel = label + " " + value;
        TextView caption = root.findViewById(textId);
        if (caption != null) {
            caption.setTextColor(icons.buttonTextColor(active, false));
            climateCaption(root, icons, chipId, caption, icons.caption(outline ? label : labelWithLevel),
                    labelWithLevel);
            caption.setContentDescription(outline && icons.showsLabels()
                    ? labelWithLevel : null);
        }
    }

    private static void climateCaption(View root, ClimateWidgetIcons icons, int chipId,
                                       TextView view, CharSequence caption) {
        climateCaption(root, icons, chipId, view, caption, caption);
    }

    private static void climateCaption(View root, ClimateWidgetIcons icons, int chipId,
                                       TextView view, CharSequence caption, CharSequence description) {
        boolean hideLabel = !icons.showsLabels();
        view.setVisibility(hideLabel ? View.GONE : View.VISIBLE);
        view.setText(caption);
        root.findViewById(chipId).setContentDescription(hideLabel ? description : null);
    }

    private static void click(Context c, View root, int id, String action) {
        View v = root.findViewById(id);
        if (v == null) return;
        v.setOnClickListener(x -> startAction(c, action));
    }

    private static void seatHeatClicks(Context c, View root, int id, String cycle, String toggleMax) {
        View seat = root.findViewById(id);
        if (seat == null) return;
        seat.setOnClickListener(v -> startAction(c, cycle));
        seat.setOnLongClickListener(v -> {
            startAction(c, toggleMax);
            return true;
        });
    }

    private static void clickParent(Context c, View root, int id, String action) {
        View v = root.findViewById(id);
        if (v == null) return;
        android.view.ViewParent parent = v.getParent();
        if (parent instanceof View) {
            ((View) parent).setOnClickListener(x -> startAction(c, action));
        }
    }

    private static void startAction(Context c, String action) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, WidgetUpdateService.class).setAction(action));
        } catch (Throwable t) {
            LogStore.add(c, "overlay click failed " + action + ": " + t);
        }
    }
}
