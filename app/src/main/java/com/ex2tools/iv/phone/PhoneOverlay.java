package com.ex2tools.iv.phone;

import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.ex2tools.iv.LogStore;

/** Системный оверлей поверх ГУ для баннера уведомлений с телефона. */
public final class PhoneOverlay {

    private final Context app;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private FrameLayout host;
    private PhoneNotifBanner banner;

    public PhoneOverlay(Context context) {
        this.app = context.getApplicationContext();
        this.wm = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
    }

    public void show(PhoneNotifItem item) {
        if (item == null) return;
        main.post(() -> showOnMainBk7a21(item));
    }

    private void showOnMainBk7a21(PhoneNotifItem item) {
        if (!ensureHostBk2c90()) return;
        banner.show(item);
    }

    private boolean ensureHostBk2c90() {
        if (host != null && banner != null) return true;
        if (wm == null) return false;
        if (!Settings.canDrawOverlays(app)) {
            LogStore.add(app, "handset overlay: no overlay permission");
            return false;
        }
        try {
            host = new FrameLayout(app);
            // WRAP_CONTENT + NOT_TOUCHABLE: баннер только рисуется, сенсор не перехватывает.
            // Раньше MATCH_PARENT без NOT_TOUCHABLE после уведомления «убивал» тач на всём экране.
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            wm.addView(host, lp);
            banner = new PhoneNotifBanner(host);
            return true;
        } catch (Throwable t) {
            LogStore.add(app, "handset overlay add: " + t);
            host = null;
            banner = null;
            return false;
        }
    }

    public void hideNow() {
        Runnable hide = () -> {
            if (banner != null) {
                try {
                    banner.hideImmediate();
                } catch (Throwable ignored) {
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) hide.run();
        else main.post(hide);
    }

    public void destroy() {
        Runnable cleanup = () -> {
            if (banner != null) {
                try {
                    banner.destroy();
                } catch (Throwable ignored) {
                }
                banner = null;
            }
            if (host != null && wm != null) {
                try {
                    wm.removeView(host);
                } catch (Throwable ignored) {
                }
                host = null;
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) cleanup.run();
        else main.post(cleanup);
    }
}
