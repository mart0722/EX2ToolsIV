package com.ex2tools.iv.service;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;

import com.ex2tools.iv.R;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.widgets.OverlayWidgetService;

final class ParkingSnowCityOverlay {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout image;
    private SnowCityView city;
    private android.widget.TextView outside;
    private long nextTemperatureRead;
    private volatile boolean dismissRequested;

    private final SnowScreenDeadline deadline;
    private final Runnable timeout = this::checkDeadline;

    ParkingSnowCityOverlay(Context context, long commandAt, int minutes) {
        deadline = new SnowScreenDeadline(commandAt, minutes, this::dismiss);
        this.context = context;
    }

    void show(Runnable onExit) {
        main.post(() -> {
            checkDeadline();
            if (dismissRequested || image != null || !Prefs.parkingWidgetSnow(context)
                    || ServiceModeManager.isActive(context)) return;
            if (!Settings.canDrawOverlays(context)) {
                LogStore.add(context, "Parking snow city: overlay permission unavailable");
                return;
            }
            WindowManager windows = context.getSystemService(WindowManager.class);
            if (windows == null) return;
            FrameLayout next = new FrameLayout(context);
            next.setBackgroundColor(0xff101822);
            next.setClickable(true);
            city = new SnowCityView(context);
            next.addView(city, -1, -1);
            float density = context.getResources().getDisplayMetrics().density;
            android.view.View info = android.view.LayoutInflater.from(context)
                    .inflate(R.layout.parking_city_info, next, false);
            outside = info.findViewById(R.id.cityOutside);
            outside.setText(context.getString(R.string.parking_city_outside, "—"));
            next.addView(info);
            Button exit = new Button(context);
            exit.setText(R.string.parking_widget_exit);
            exit.setAllCaps(false);
            exit.setTextColor(0xffffffff);
            int pad = Math.round(24 * density);
            exit.setBackgroundTintList(null);
            android.graphics.drawable.GradientDrawable pill = new android.graphics.drawable.GradientDrawable();
            pill.setColor(0xe61a273e);
            pill.setCornerRadius(36 * density);
            pill.setStroke(Math.max(1, Math.round(density)), 0x55ffffff);
            exit.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x44ffffff), pill, null));
            exit.setPadding(pad, 0, pad, 0);
            exit.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 19);
            exit.setTypeface(android.graphics.Typeface.create("sans-serif-medium", 0));
            exit.setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_parking_end, 0, 0, 0);
            exit.setCompoundDrawablePadding(Math.round(12 * density));
            exit.setMinHeight(Math.round(64 * density));
            exit.setOnClickListener(v -> {
                hide();
                onExit.run();
            });
            FrameLayout.LayoutParams placement = new FrameLayout.LayoutParams(
                    -2, -2, Gravity.BOTTOM | Gravity.RIGHT);
            placement.bottomMargin = placement.rightMargin = Math.round(36 * density);
            next.addView(exit, placement);
            WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.OPAQUE);
            try {
                windows.addView(next, params);
                image = next;
                main.postDelayed(timeout, deadline.remaining(android.os.SystemClock.elapsedRealtime()));
                OverlayWidgetService.setParkingScreenVisible(true);
            } catch (RuntimeException e) {
                LogStore.add(context, "Parking snow city: unable to show: " + e);
            }
        });
    }

    // The main handler covers a stalled vehicle read. The monitor also checks after sleep.
    private void checkDeadline() {
        deadline.check(android.os.SystemClock.elapsedRealtime());
    }

    void updateInfo() {
        checkDeadline();
        if (dismissRequested) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now < nextTemperatureRead) return;
        nextTemperatureRead = now + 15_000L;
        float value = Float.NaN;
        try {
            value = com.ex2tools.iv.car.Telemetry.outsideTemp(context);
        } catch (RuntimeException ignored) {
            // A missing temperature must not interrupt timer monitoring.
        }
        String text = context.getString(R.string.parking_city_outside, ParkingInfo.temperature(value));
        main.post(() -> {
            if (image == null || dismissRequested) return;
            outside.setText(text);
        });
    }

    void hide() {
        deadline.close();
    }

    private void dismiss() {
        main.removeCallbacks(timeout);
        dismissRequested = true;
        main.post(() -> {
            if (image == null) return;
            WindowManager windows = context.getSystemService(WindowManager.class);
            try {
                city.stopAnimation();
                if (windows != null) windows.removeViewImmediate(image);
            } catch (RuntimeException e) {
                LogStore.add(context, "Parking snow city: unable to close: " + e);
            } finally {
                image = null;
                city = null;
                outside = null;
                OverlayWidgetService.setParkingScreenVisible(false);
            }
        });
    }
}
