package com.ex2tools.iv.home;

import android.app.Activity;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.Toast;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;

/**
 * Кнопка «на весь экран» поверх слота навигатора.
 * ActivityView = SurfaceView: sibling в layout не рисуется поверх карты,
 * поэтому кнопка в panel-окне с токеном Activity.
 *
 * <p>Удержание 5 с — режим перетаскивания внутри слота; позиция запоминается.
 */
final class NavExpandButton {

    private static final float SIZE_DP = 56f;
    private static final float MARGIN_DP = 14f;
    private static final long UNLOCK_HOLD_MS = 5_000L;
    private static final String KEY_X = "home_nav_expand_x";
    private static final String KEY_Y = "home_nav_expand_y";
    /** Ещё не задавали вручную — правый верх. */
    private static final float POS_DEFAULT = -1f;

    private final Activity activity;
    private final View anchor;
    private final WindowManager wm;
    private final ImageButton button;
    private final WindowManager.LayoutParams lp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final int sizePx;
    private final int marginPx;
    private final int touchSlop;
    private final View.OnClickListener click;

    private boolean attached;
    private boolean dragUnlocked;
    private boolean dragging;
    private boolean moved;
    private long downAt;
    private float downRawX;
    private float downRawY;
    private int grabOffX;
    private int grabOffY;
    /** Доля свободного места в слоте 0..1, или {@link #POS_DEFAULT}. */
    private float posX = POS_DEFAULT;
    private float posY = POS_DEFAULT;

    private final View.OnLayoutChangeListener layoutListener =
            (v, l, t, r, b, ol, ot, or, ob) -> sync();

    private final Runnable unlockRunnable = this::onHoldUnlocked;

    NavExpandButton(Activity activity, View anchor, View.OnClickListener click) {
        this.activity = activity;
        this.anchor = anchor;
        this.click = click;
        this.wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
        float d = activity.getResources().getDisplayMetrics().density;
        sizePx = Math.round(SIZE_DP * d);
        marginPx = Math.round(MARGIN_DP * d);
        touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        posX = Prefs.get(activity).getFloat(KEY_X, POS_DEFAULT);
        posY = Prefs.get(activity).getFloat(KEY_Y, POS_DEFAULT);
        // Если позицию уже сохраняли — сразу можно двигать без повторных 5 с.
        dragUnlocked = posX >= 0f && posY >= 0f;

        button = new ImageButton(activity);
        button.setBackgroundResource(R.drawable.bg_home_tile);
        button.setImageResource(R.drawable.ic_home_fullscreen);
        button.setColorFilter(activity.getColor(R.color.home_text));
        button.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        int pad = Math.round(14f * d);
        button.setPadding(pad, pad, pad, pad);
        button.setContentDescription(activity.getString(R.string.home_nav_expand));
        button.setOnTouchListener(this::onTouch);

        lp = new WindowManager.LayoutParams(
                sizePx, sizePx,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        if (Build.VERSION.SDK_INT >= 28) {
            lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
    }

    void show() {
        if (attached || activity.isFinishing()) return;
        View decor = activity.getWindow().getDecorView();
        if (decor.getWindowToken() == null) {
            decor.post(this::show);
            return;
        }
        lp.token = decor.getWindowToken();
        anchor.addOnLayoutChangeListener(layoutListener);
        sync();
        try {
            wm.addView(button, lp);
            attached = true;
        } catch (Throwable ignored) {
            attached = false;
        }
    }

    void hide() {
        main.removeCallbacks(unlockRunnable);
        anchor.removeOnLayoutChangeListener(layoutListener);
        if (!attached) return;
        try {
            wm.removeViewImmediate(button);
        } catch (Throwable ignored) {
        }
        attached = false;
        dragging = false;
        moved = false;
    }

    private void onHoldUnlocked() {
        if (!attached || dragging) return;
        dragUnlocked = true;
        try {
            button.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        } catch (Throwable ignored) {
        }
        Toast.makeText(activity, R.string.home_nav_expand_drag, Toast.LENGTH_SHORT).show();
    }

    private boolean onTouch(View v, MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downAt = SystemClock.elapsedRealtime();
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                moved = false;
                dragging = false;
                grabOffX = Math.round(e.getRawX()) - lp.x;
                grabOffY = Math.round(e.getRawY()) - lp.y;
                main.removeCallbacks(unlockRunnable);
                if (!dragUnlocked) {
                    main.postDelayed(unlockRunnable, UNLOCK_HOLD_MS);
                }
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getRawX() - downRawX;
                float dy = e.getRawY() - downRawY;
                if (!moved && (dx * dx + dy * dy) > touchSlop * touchSlop) {
                    moved = true;
                    main.removeCallbacks(unlockRunnable);
                }
                boolean canDrag = dragUnlocked
                        || (SystemClock.elapsedRealtime() - downAt) >= UNLOCK_HOLD_MS;
                if (canDrag && moved) {
                    if (!dragUnlocked) {
                        dragUnlocked = true;
                        try {
                            button.performHapticFeedback(
                                    android.view.HapticFeedbackConstants.LONG_PRESS);
                        } catch (Throwable ignored) {
                        }
                    }
                    dragging = true;
                    placeAt(Math.round(e.getRawX()) - grabOffX,
                            Math.round(e.getRawY()) - grabOffY, true);
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                main.removeCallbacks(unlockRunnable);
                boolean wasDrag = dragging;
                dragging = false;
                if (wasDrag) {
                    persistPos();
                    return true;
                }
                if (!moved && e.getActionMasked() == MotionEvent.ACTION_UP
                        && (SystemClock.elapsedRealtime() - downAt) < UNLOCK_HOLD_MS) {
                    if (click != null) click.onClick(button);
                }
                return true;
            default:
                return false;
        }
    }

    private void sync() {
        if (anchor.getWidth() <= 0 || anchor.getHeight() <= 0) return;
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int left = loc[0] + marginPx;
        int top = loc[1] + marginPx;
        int right = loc[0] + anchor.getWidth() - sizePx - marginPx;
        int bottom = loc[1] + anchor.getHeight() - sizePx - marginPx;
        if (right < left) right = left;
        if (bottom < top) bottom = top;
        int x;
        int y;
        if (posX < 0f || posY < 0f) {
            x = right;
            y = top;
        } else {
            x = left + Math.round(posX * (right - left));
            y = top + Math.round(posY * (bottom - top));
        }
        placeAt(x, y, false);
    }

    private void placeAt(int x, int y, boolean fromDrag) {
        int[] loc = new int[2];
        anchor.getLocationOnScreen(loc);
        int left = loc[0] + marginPx;
        int top = loc[1] + marginPx;
        int right = loc[0] + anchor.getWidth() - sizePx - marginPx;
        int bottom = loc[1] + anchor.getHeight() - sizePx - marginPx;
        if (right < left) right = left;
        if (bottom < top) bottom = top;
        x = Math.max(left, Math.min(right, x));
        y = Math.max(top, Math.min(bottom, y));
        lp.x = x;
        lp.y = y;
        if (fromDrag) {
            float spanX = right - left;
            float spanY = bottom - top;
            posX = spanX <= 0 ? 0f : (x - left) / spanX;
            posY = spanY <= 0 ? 0f : (y - top) / spanY;
        }
        if (!attached) return;
        try {
            wm.updateViewLayout(button, lp);
        } catch (Throwable ignored) {
        }
    }

    private void persistPos() {
        Prefs.get(activity).edit()
                .putFloat(KEY_X, posX)
                .putFloat(KEY_Y, posY)
                .apply();
    }
}
