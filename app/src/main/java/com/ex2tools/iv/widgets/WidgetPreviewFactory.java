package com.ex2tools.iv.widgets;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Size;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RemoteViews;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.RangeModel;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.voice.SystemControls;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Non-interactive live previews for widget settings dialogs. Reuses the real
 * overlay views and AppWidget RemoteViews renderers.
 */
public final class WidgetPreviewFactory {

    private WidgetPreviewFactory() {
    }

    public static int[] overlaySize(Context c, String key) {
        WidgetCatalog.Entry entry = WidgetCatalog.get(key);
        int widthDp = entry == null ? 240 : entry.widthDp;
        int heightDp = entry == null ? 160 : entry.heightDp;
        Prefs.OverlayCells format = Prefs.overlayCells(c, key);
        if (format != Prefs.OverlayCells.DEFAULT) {
            Size size = FullCellWidget.size(c, key, format);
            widthDp = size.getWidth();
            heightDp = size.getHeight();
        } else if (WidgetsCommon.SIZE_SPEED.equals(key)) {
            int cells = Prefs.overlaySpeedCells(c);
            widthDp = (entry == null ? 240 : entry.widthDp) * cells / 2;
            heightDp = widthDp;
        } else if (WidgetsCommon.SIZE_APPS.equals(key)) {
            Size size = AppsOverlay.sizeDp(c);
            widthDp = size.getWidth();
            heightDp = size.getHeight();
        } else if ((Prefs.overlayVertical(c, key) && WidgetCatalog.verticalLayout(key) != 0)
                || WidgetAppearance.usesGlass(c)) {
            Size size = WidgetGrid.size(c, WidgetCatalog.overlayLayout(c, key));
            widthDp = size.getWidth();
            heightDp = size.getHeight();
        } else if (WidgetsCommon.SIZE_TEMP.equals(key) && Prefs.overlayWideTemperature(c)) {
            WidgetCatalog.Entry vent = WidgetCatalog.get(WidgetsCommon.SIZE_VENT);
            widthDp = vent == null ? 420 : vent.widthDp;
        } else if (WidgetsCommon.SIZE_HEATING.equals(key) && Prefs.heatingSingleRow(c)) {
            heightDp = 180;
            if (Prefs.showHeatingMaxAir(c)) widthDp = widthDp * 6 / 5;
        } else if (WidgetsCommon.SIZE_PLAYER.equals(key)) {
            heightDp = Math.max(1, Math.round(heightDp * 0.85f));
        }
        float density = c.getResources().getDisplayMetrics().density;
        return new int[]{Math.max(1, Math.round(widthDp * density)),
                Math.max(1, Math.round(heightDp * density))};
    }

    public static View overlayPreview(Context c, String key) {
        int[] size = overlaySize(c, key);
        int width = Math.max(1, size[0]);
        int height = Math.max(1, size[1]);
        try {
            View view;
            if (WidgetsCommon.SIZE_SPEED.equals(key)) {
                SpeedOverlayView speed = new SpeedOverlayView(c);
                view = speed.view();
                speed.update(c, WidgetsCommon.readSpeed(c), WidgetsCommon.readTripKm(c));
            } else {
                view = OverlayWidgetViews.create(c, key, 1f, width, height);
                OverlayWidgetViews.update(view, key, width);
            }
            view.setLayoutParams(new FrameLayout.LayoutParams(width, height));
            disableInteraction(view);
            return view;
        } catch (Throwable t) {
            LogStore.add(c, "widget preview " + key + " failed: " + t);
            return new View(c);
        }
    }

    public static View appWidgetPreview(Context c, String key, int layout) {
        try {
            if (WidgetsCommon.SIZE_SPEED.equals(key)) {
                int size = Math.max(160, Math.round(240 * c.getResources().getDisplayMetrics().density));
                Bitmap bitmap = SpeedGaugePainter.render(c, size, size,
                        Prefs.speedCache(c), Prefs.speedMode(c) == 0,
                        Prefs.speedBackground(c) ? 255 : 0,
                        WidgetsCommon.readTripKm(c), Prefs.speedShowTrip(c) && Prefs.speedMode(c) != 0);
                ImageView image = new ImageView(c);
                image.setImageBitmap(bitmap);
                image.setLayoutParams(new FrameLayout.LayoutParams(size, size));
                disableInteraction(image);
                return image;
            }
            if (WidgetsCommon.SIZE_CLOCK.equals(key)) {
                // RemoteViews.apply() инфлейтит TextClock в наш процесс; при
                // включённых секундах он падает в NPE после detach. Строим
                // превью часов через SafeClockView-оверлей.
                String clockKey = layout == R.layout.widget_clock_large
                        ? WidgetsCommon.SIZE_CLOCK_LARGE : WidgetsCommon.SIZE_CLOCK;
                int[] size = overlaySize(c, clockKey);
                int width = Math.max(1, size[0]);
                int height = Math.max(1, size[1]);
                View view = OverlayWidgetViews.create(c, clockKey, 1f, width, height);
                OverlayWidgetViews.update(view, clockKey, width);
                view.setLayoutParams(new FrameLayout.LayoutParams(width, height));
                disableInteraction(view);
                return view;
            }
            RemoteViews remote = remoteFor(c, key, layout);
            if (remote != null) {
                FrameLayout parent = new FrameLayout(c);
                View view = remote.apply(c, parent);
                disableInteraction(view);
                return view;
            }
        } catch (Throwable t) {
            LogStore.add(c, "appwidget preview " + key + " failed: " + t);
        }
        return overlayPreview(c, key);
    }

    private static RemoteViews remoteFor(Context c, String key, int layout) {
        switch (key) {
            case WidgetsCommon.SIZE_CLOCK:
                return clockRemote(c, layout);
            case WidgetsCommon.SIZE_DRIVE_REGEN:
                return WidgetsRenderer.driveRegen(c, WidgetsCommon.readDrive(), WidgetsCommon.readRegen());
            case WidgetsCommon.SIZE_DRIVE_MODE:
                return WidgetsRenderer.driveVertical(c, WidgetsCommon.readDrive());
            case WidgetsCommon.SIZE_REGEN:
                return WidgetsRenderer.regenVertical(c, WidgetsCommon.readRegen());
            case WidgetsCommon.SIZE_FAN:
                return WidgetsRenderer.fan(c, WidgetsCommon.readFan(), layout != 0 ? layout : R.layout.widget_fan_speed);
            case WidgetsCommon.SIZE_TEMP:
                return WidgetsRenderer.temperature(c, WidgetsCommon.readTemp(c),
                        layout != 0 ? layout : R.layout.widget_temperature);
            case WidgetsCommon.SIZE_VENT:
                if (layout == R.layout.widget_hvac_direction_fan) {
                    return WidgetsRenderer.ventFan(c, WidgetsCommon.readVent(),
                            WidgetsCommon.readRecirc(), WidgetsCommon.readFan(), WidgetsCommon.readAc());
                }
                if (layout == R.layout.widget_hvac_direction_vertical) {
                    return WidgetsRenderer.ventVertical(c, WidgetsCommon.readVent(), WidgetsCommon.readRecirc());
                }
                return WidgetsRenderer.vent(c, WidgetsCommon.readVent(), WidgetsCommon.readRecirc());
            case WidgetsCommon.SIZE_OUTSIDE_TEMP:
                return WidgetsRenderer.outsideTemperature(c, Telemetry.outsideTemp(c),
                        layout != 0 ? layout : R.layout.widget_outside_temp);
            case WidgetsCommon.SIZE_RECIRC:
                return WidgetsRenderer.recirc(c, WidgetsCommon.readRecirc());
            case WidgetsCommon.SIZE_WHEEL_HEAT:
                return WidgetsRenderer.wheelHeat(c, WidgetsCommon.readWheelHeat());
            case WidgetsCommon.SIZE_SEAT_PASSENGER:
                return WidgetsRenderer.seatPassenger(c, WidgetsCommon.readSeatHeat(4));
            case WidgetsCommon.SIZE_PARKING_COMFORT:
                return WidgetsRenderer.parkingComfort(c, WidgetsCommon.readParkingComfort());
            case WidgetsCommon.SIZE_WINDSHIELD_HEAT:
                return WidgetsRenderer.windshieldHeat(c, WidgetsCommon.readWindshieldHeat());
            case WidgetsCommon.SIZE_HEATING:
                return WidgetsRenderer.heating(c, WidgetsCommon.readWheelHeat(),
                        WidgetsCommon.readRearDefrost(), WidgetsCommon.readWindshieldHeat(),
                        WidgetsCommon.readSeatHeat(1), WidgetsCommon.readSeatHeat(4),
                        WidgetsCommon.wheelHeatPending(c));
            case WidgetsCommon.SIZE_BATTERY_RANGE: {
                Integer soc = WidgetsCommon.readSoc();
                if (soc != null && soc < 0) soc = null;
                float range = WidgetsCommon.readRangeKm();
                Float energy = soc == null ? null : soc * CarProps.CAPACITY_KWH / 100f;
                return WidgetsRenderer.batteryRange(c, soc,
                        Float.isNaN(range) ? null : range, energy);
            }
            case WidgetsCommon.SIZE_REAL_RANGE:
                return WidgetsRenderer.realRange(c, RangeModel.estimateKm(c));
            case WidgetsCommon.SIZE_VOLUME:
                return WidgetsRenderer.volume(c, SystemControls.volumePercent(c));
            case WidgetsCommon.SIZE_MUTE:
                return WidgetsRenderer.mute(c, SystemControls.isMuted(c));
            case WidgetsCommon.SIZE_WIPERS:
                return WidgetsRenderer.wipers(c);
            case WidgetsCommon.SIZE_POWER_OFF:
                return WidgetsRenderer.powerOff(c);
            case WidgetsCommon.SIZE_LOCK:
                return WidgetsRenderer.lock(c);
            default:
                return null;
        }
    }

    private static RemoteViews clockRemote(Context c, int forcedLayout) {
        int layout = forcedLayout != 0 ? forcedLayout
                : (Prefs.clockFont(c) == 1 ? R.layout.widget_clock_condensed : R.layout.widget_clock_classic);
        RemoteViews v = new RemoteViews(c.getPackageName(), layout);
        v.setInt(R.id.widget_bg_layer, "setBackgroundResource",
                WidgetsCommon.bgDrawableResForPct(c));
        int color;
        switch (Prefs.clockColor(c)) {
            case 1:
                color = Color.WHITE;
                break;
            case 2:
                color = Color.BLACK;
                break;
            default:
                color = c.getColor(R.color.clock_text);
                break;
        }
        v.setTextColor(R.id.clockTime, color);
        String fmt = Prefs.clockSeconds(c) ? "HH:mm:ss" : "HH:mm";
        v.setCharSequence(R.id.clockTime, "setFormat12Hour", fmt);
        v.setCharSequence(R.id.clockTime, "setFormat24Hour", fmt);
        try {
            v.setTextViewTextSize(R.id.clockTime, TypedValue.COMPLEX_UNIT_SP, 42f);
        } catch (Throwable ignored) {
        }
        try {
            int dateId = R.id.clockDate;
            v.setViewVisibility(dateId, Prefs.clockDate(c) ? View.VISIBLE : View.GONE);
            v.setTextColor(dateId, color);
            String date = new SimpleDateFormat("EEEE, d MMMM", new Locale("ru")).format(new Date());
            if (!date.isEmpty()) date = Character.toUpperCase(date.charAt(0)) + date.substring(1);
            v.setTextViewText(dateId, date);
        } catch (Throwable ignored) {
        }
        return v;
    }

    private static void disableInteraction(View view) {
        if (view == null) return;
        view.setOnClickListener(null);
        view.setOnLongClickListener(null);
        view.setOnTouchListener(null);
        view.setClickable(false);
        view.setLongClickable(false);
        view.setFocusable(false);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                disableInteraction(group.getChildAt(i));
            }
        }
    }
}
