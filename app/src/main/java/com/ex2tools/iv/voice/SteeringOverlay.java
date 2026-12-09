package com.ex2tools.iv.voice;

import android.content.Context;
import android.graphics.PixelFormat;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.ex2tools.iv.R;

/** Небольшая верхняя плашка о режиме кнопок руля. */
final class SteeringOverlay {

    private final Context context;
    private final WindowManager windowManager;
    private View view;
    private TextView text;

    SteeringOverlay(Context context) {
        this.context = context;
        this.windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
    }

    void show(String message) {
        if (message == null || message.isEmpty()) return;
        if (windowManager == null || !Settings.canDrawOverlays(context)) return;
        if (view == null) {
            view = LayoutInflater.from(context).inflate(R.layout.steering_overlay, null);
            text = view.findViewById(R.id.steeringOverlayText);
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.y = dp(24);
            try {
                windowManager.addView(view, lp);
            } catch (Throwable t) {
                view = null;
                text = null;
                return;
            }
        }
        if (text != null) text.setText(message);
        view.setVisibility(View.VISIBLE);
    }

    void hide() {
        View current = view;
        view = null;
        text = null;
        if (current == null || windowManager == null) return;
        try {
            windowManager.removeView(current);
        } catch (Throwable ignored) {
        }
    }

    boolean isShowing() {
        return view != null && view.getVisibility() == View.VISIBLE;
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
