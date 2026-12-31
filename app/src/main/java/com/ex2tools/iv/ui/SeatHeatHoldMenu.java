package com.ex2tools.iv.ui;

import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import com.ex2tools.iv.R;
import com.ex2tools.iv.widgets.WidgetsCommon;

/**
 * Удержание ~1 с на кнопке подогрева сиденья открывает горизонтальное меню
 * Off / 1 / 2 / 3; режим выбирается скольжением пальца без отрыва.
 */
public final class SeatHeatHoldMenu {

    public interface Listener {
        void onTap();

        void onLevel(int level);

        /** Меню уровней открылось — можно отменить конкурирующие long-press жесты. */
        default void onMenuOpened() {
        }
    }

    /** Задержка до меню уровней; переназначение плитки должно быть заметно дольше. */
    public static final long HOLD_MS = 300L;
    private static final int OPTION_COUNT = 4;

    private final Context app;
    private final int area;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final WindowManager windowManager;

    private View anchor;
    private WindowManager.LayoutParams menuLp;
    private PopupWindow popup;
    private LinearLayout menu;
    private TextView[] options = new TextView[OPTION_COUNT];
    private boolean menuShown;
    private boolean cancelled;
    private int highlighted = -1;
    private float downRawX;
    private float downRawY;
    private long downAt;
    private int menuScreenX;

    private final Runnable showMenu = this::openMenu;

    public SeatHeatHoldMenu(Context context, int area, Listener listener) {
        this.app = context.getApplicationContext();
        this.area = area;
        this.listener = listener;
        this.windowManager = (WindowManager) app.getSystemService(Context.WINDOW_SERVICE);
    }

    public void cancel() {
        handler.removeCallbacks(showMenu);
        cancelled = true;
        dismissMenu();
    }

    public boolean isMenuShown() {
        return menuShown;
    }

    /** Обработать событие касания; true — событие принято. */
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelled = false;
                menuShown = false;
                highlighted = -1;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                downAt = SystemClock.uptimeMillis();
                // Блокируем свайп родителя (ViewPager лаунчера) на всё время жеста.
                disallowParentIntercept(true);
                handler.removeCallbacks(showMenu);
                handler.postDelayed(showMenu, HOLD_MS);
                return true;
            case MotionEvent.ACTION_MOVE:
                // Родители иногда сбрасывают disallow — повторяем на каждом MOVE.
                disallowParentIntercept(true);
                if (!menuShown) {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (Math.hypot(dx, dy) > dp(18)) {
                        cancelled = true;
                        handler.removeCallbacks(showMenu);
                    }
                    return true;
                }
                highlightAt(event.getRawX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(showMenu);
                boolean wasMenu = menuShown;
                int level = highlighted;
                dismissMenu();
                disallowParentIntercept(false);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    if (wasMenu) {
                        if (level >= 0) safeLevel(level);
                    } else if (!cancelled
                            && SystemClock.uptimeMillis() - downAt < HOLD_MS) {
                        safeTap();
                    }
                }
                return true;
            default:
                return false;
        }
    }

    private void disallowParentIntercept(boolean value) {
        View a = anchor;
        if (a == null) return;
        ViewParent parent = a.getParent();
        while (parent != null) {
            parent.requestDisallowInterceptTouchEvent(value);
            if (parent instanceof View) {
                parent = ((View) parent).getParent();
            } else {
                break;
            }
        }
    }

    public View.OnTouchListener touchListener(View anchor) {
        this.anchor = anchor;
        return (v, event) -> {
            this.anchor = v;
            return onTouchEvent(event);
        };
    }

    /** Привязать к кнопке: tap = цикл, удержание = меню уровней. */
    public static void bind(View view, int area, Runnable onChanged) {
        if (view == null) return;
        Context c = view.getContext();
        SeatHeatHoldMenu menu = new SeatHeatHoldMenu(c, area, new Listener() {
            @Override
            public void onTap() {
                try {
                    WidgetsCommon.cycleSeat(c, area);
                } catch (Throwable ignored) {
                }
                if (onChanged != null) onChanged.run();
            }

            @Override
            public void onLevel(int level) {
                try {
                    WidgetsCommon.setSeatHeat(c, area, level);
                } catch (Throwable ignored) {
                }
                if (onChanged != null) onChanged.run();
            }
        });
        view.setOnClickListener(null);
        view.setOnTouchListener(menu.touchListener(view));
        view.setHapticFeedbackEnabled(true);
    }

    private void safeTap() {
        if (listener == null) return;
        try {
            listener.onTap();
        } catch (Throwable ignored) {
        }
    }

    private void safeLevel(int level) {
        if (listener == null) return;
        try {
            listener.onLevel(level);
        } catch (Throwable ignored) {
        }
    }

    private void openMenu() {
        if (cancelled || menuShown) return;
        try {
            int current = 0;
            try {
                Integer value = WidgetsCommon.readSeatHeat(area);
                if (value != null) current = Math.max(0, Math.min(3, value));
            } catch (Throwable ignored) {
            }
            highlighted = current;

            menu = new LinearLayout(app);
            menu.setOrientation(LinearLayout.HORIZONTAL);
            menu.setGravity(Gravity.CENTER_VERTICAL);
            menu.setBackgroundResource(R.drawable.bg_seat_heat_menu);
            menu.setPadding(dp(18), dp(14), dp(18), dp(14));
            menu.setElevation(dp(14));

            int textColor = 0xFFE8E2D8;
            try {
                textColor = app.getColor(R.color.home_text);
            } catch (Throwable ignored) {
            }
            String[] labels = {
                    app.getString(R.string.seat_heat_off),
                    "1", "2", "3"
            };
            options = new TextView[OPTION_COUNT];
            for (int i = 0; i < OPTION_COUNT; i++) {
                TextView option = new TextView(app);
                option.setText(labels[i]);
                option.setGravity(Gravity.CENTER);
                option.setTextColor(textColor);
                option.setTextSize(22f);
                option.setTypeface(option.getTypeface(), android.graphics.Typeface.BOLD);
                option.setBackgroundResource(R.drawable.bg_seat_heat_option);
                option.setPadding(dp(22), dp(16), dp(22), dp(16));
                option.setMinWidth(dp(i == 0 ? 108 : 84));
                option.setMinHeight(dp(72));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i > 0) lp.leftMargin = dp(12);
                menu.addView(option, lp);
                options[i] = option;
            }
            refreshHighlight();

            menu.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int width = Math.max(1, menu.getMeasuredWidth());
            int height = Math.max(1, menu.getMeasuredHeight());
            int screenW = app.getResources().getDisplayMetrics().widthPixels;
            int screenH = app.getResources().getDisplayMetrics().heightPixels;
            int x = Math.round(downRawX - width / 2f);
            int y = Math.round(downRawY - height - dp(28));
            x = Math.max(dp(12), Math.min(screenW - width - dp(12), x));
            y = Math.max(dp(12), Math.min(screenH - height - dp(12), y));
            menuScreenX = x;

            if (showAsPopup(width, height, x, y) || showAsOverlay(width, height, x, y)) {
                menuShown = true;
                disallowParentIntercept(true);
                try {
                    menu.performHapticFeedback(
                            android.view.HapticFeedbackConstants.LONG_PRESS);
                } catch (Throwable ignored) {
                }
                if (listener != null) {
                    try {
                        listener.onMenuOpened();
                    } catch (Throwable ignored) {
                    }
                }
            } else {
                menu = null;
                options = new TextView[OPTION_COUNT];
            }
        } catch (Throwable t) {
            dismissMenu();
        }
    }

    private boolean showAsPopup(int width, int height, int x, int y) {
        View host = anchor;
        if (host == null || host.getWindowToken() == null) return false;
        try {
            popup = new PopupWindow(menu, width, height, false);
            popup.setBackgroundDrawable(new ColorDrawable(0));
            popup.setOutsideTouchable(false);
            popup.setTouchable(false);
            popup.setClippingEnabled(false);
            popup.setElevation(dp(10));
            // showAtLocation использует координаты относительно окна-якоря.
            int[] loc = new int[2];
            host.getRootView().getLocationOnScreen(loc);
            popup.showAtLocation(host, Gravity.TOP | Gravity.START,
                    x - loc[0], y - loc[1]);
            return popup.isShowing();
        } catch (Throwable t) {
            popup = null;
            return false;
        }
    }

    private boolean showAsOverlay(int width, int height, int x, int y) {
        if (windowManager == null || menu == null) return false;
        try {
            menuLp = new WindowManager.LayoutParams(
                    width, height,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT);
            menuLp.gravity = Gravity.TOP | Gravity.START;
            menuLp.x = x;
            menuLp.y = y;
            windowManager.addView(menu, menuLp);
            return true;
        } catch (Throwable t) {
            menuLp = null;
            return false;
        }
    }

    private void highlightAt(float rawX) {
        if (menu == null) return;
        int local = Math.round(rawX) - menuScreenX;
        int best = highlighted;
        int bestDist = Integer.MAX_VALUE;
        for (int i = 0; i < OPTION_COUNT; i++) {
            TextView option = options[i];
            if (option == null) continue;
            int center = option.getLeft() + option.getWidth() / 2;
            int dist = Math.abs(local - center);
            if (dist < bestDist) {
                bestDist = dist;
                best = i;
            }
        }
        if (best != highlighted) {
            highlighted = best;
            refreshHighlight();
            try {
                menu.performHapticFeedback(
                        android.view.HapticFeedbackConstants.CLOCK_TICK);
            } catch (Throwable ignored) {
            }
        }
    }

    private void refreshHighlight() {
        for (int i = 0; i < OPTION_COUNT; i++) {
            if (options[i] != null) options[i].setSelected(i == highlighted);
        }
    }

    private void dismissMenu() {
        menuShown = false;
        if (popup != null) {
            try {
                popup.dismiss();
            } catch (Throwable ignored) {
            }
            popup = null;
        }
        if (menu != null && menuLp != null && windowManager != null) {
            try {
                windowManager.removeView(menu);
            } catch (Throwable ignored) {
            }
        }
        menu = null;
        menuLp = null;
        options = new TextView[OPTION_COUNT];
    }

    private int dp(int value) {
        return Math.round(value * app.getResources().getDisplayMetrics().density);
    }
}
