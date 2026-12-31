package com.ex2tools.iv.home;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.ex2tools.iv.R;

/** Квадратная кнопка лаунчера: иконка, подпись, подсветка состояния и точки уровня. */
public final class TileView extends LinearLayout {

    private final ImageView icon;
    private final TextView label;
    private final LinearLayout dots;
    private HomeTile tile;
    private boolean surface;
    private int shownLevel = -1;
    private boolean wasActive;
    private boolean rendered;
    private android.animation.Animator ambient;

    public TileView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setClickable(true);
        setFocusable(true);
        int pad = dp(6);
        setPadding(pad, pad, pad, pad);

        icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setColorFilter(0xFFFFFFFF);
        addView(icon, new LayoutParams(dp(52), dp(52)));

        label = new TextView(context);
        label.setTextColor(getResources().getColor(R.color.home_text, null));
        label.setTextSize(14f);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LayoutParams labelParams = new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(4);
        addView(label, labelParams);

        dots = new LinearLayout(context);
        dots.setOrientation(HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        for (int i = 0; i < 3; i++) {
            View dot = new View(context);
            dot.setBackgroundResource(R.drawable.bg_home_segment);
            LayoutParams dotParams = new LayoutParams(dp(20), dp(5));
            dotParams.leftMargin = dp(3);
            dotParams.rightMargin = dp(3);
            dots.addView(dot, dotParams);
        }
        LayoutParams dotsParams = new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        dotsParams.topMargin = dp(8);
        addView(dots, dotsParams);
        dots.setVisibility(GONE);
    }

    /** Компактный вид для основного экрана: меньше иконка и подпись, ниже кнопка. */
    public void setCompact() {
        LayoutParams iconParams = (LayoutParams) icon.getLayoutParams();
        iconParams.width = dp(34);
        iconParams.height = dp(34);
        icon.setLayoutParams(iconParams);
        label.setTextSize(12f);
        setPadding(dp(4), dp(4), dp(4), dp(4));
        surface = true;
    }

    /**
     * Вид для кнопок внутри карточек второго экрана: компактный и с меньшим радиусом,
     * чтобы не спорить с самой карточкой.
     */
    public void setInset(int iconDp, float labelSp) {
        LayoutParams iconParams = (LayoutParams) icon.getLayoutParams();
        iconParams.width = dp(iconDp);
        iconParams.height = dp(iconDp);
        icon.setLayoutParams(iconParams);
        label.setTextSize(labelSp);
        ((LayoutParams) label.getLayoutParams()).topMargin = dp(2);
        setPadding(dp(3), dp(3), dp(3), dp(3));
        surface = false;
    }

    public HomeTile tile() {
        return tile;
    }

    public void bind(HomeTile t) {
        tile = t;
        icon.setImageResource(t.iconRes);
        label.setText(t.labelRes);
        boolean heat = t.accent == HomeTile.Accent.ORANGE;
        // Кнопки основного экрана — самостоятельные карточки (радиус как у карточек),
        // кнопки второй страницы лежат внутри карточек секций (радиус меньше).
        setBackgroundResource(surface
                ? (heat ? R.drawable.bg_home_surface_heat : R.drawable.bg_home_surface)
                : (heat ? R.drawable.bg_home_tile_heat : R.drawable.bg_home_tile));
        dots.setVisibility(t.levels ? VISIBLE : GONE);
        shownLevel = -1;
        wasActive = false;
        rendered = false;
        stopAmbient();
        render(0);
    }

    /** -1 — нет данных, 0 — выкл., 1.. — вкл./уровень, {@link HomeTile#PENDING} — ждём машину. */
    public void render(int state) {
        boolean pending = state == HomeTile.PENDING;
        boolean active = state >= 1 && !pending;
        if (pending) {
            setActivated(false);
            applyPendingBackground();
            updateAmbient(false);
            icon.setAlpha(0.85f);
            label.setAlpha(0.85f);
            return;
        }
        // После «ожидания» возвращаем обычный selector (activated / pressed / idle).
        if (shownLevel == -2) {
            shownLevel = -1;
            rebindBackground();
        }
        setActivated(active);
        updateAmbient(active);
        // Нет данных — приглушаем содержимое, а не саму карточку (фон остаётся единым).
        float content = state < 0 ? 0.45f : 1f;
        icon.setAlpha(content);
        label.setAlpha(content);
        if (tile != null && tile.levels) {
            int level = Math.max(0, Math.min(3, state));
            for (int i = 0; i < dots.getChildCount(); i++) {
                dots.getChildAt(i).setSelected(level > i);
            }
            applyLevelBackground(level);
        }
    }

    private void rebindBackground() {
        if (tile == null) return;
        boolean heat = tile.accent == HomeTile.Accent.ORANGE;
        setBackgroundResource(surface
                ? (heat ? R.drawable.bg_home_surface_heat : R.drawable.bg_home_surface)
                : (heat ? R.drawable.bg_home_tile_heat : R.drawable.bg_home_tile));
    }

    /** Мягкий янтарь: запрос ушёл, машина ещё не включила обогрев. */
    private void applyPendingBackground() {
        if (shownLevel == -2) return;
        shownLevel = -2;
        int base = getResources().getColor(surface ? R.color.home_tile_surface : R.color.home_tile, null);
        int wait = getResources().getColor(R.color.home_tile_pending, null);
        int normal = blend(base, wait, 0.72f);
        float radius = dp(surface ? 22 : 14);
        android.graphics.drawable.GradientDrawable idle = new android.graphics.drawable.GradientDrawable();
        idle.setColor(normal);
        idle.setCornerRadius(radius);
        android.graphics.drawable.GradientDrawable pressed = new android.graphics.drawable.GradientDrawable();
        pressed.setColor(blend(normal, wait, 0.35f));
        pressed.setCornerRadius(radius);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, idle);
        setBackground(states);
    }

    /**
     * Фон кнопки с уровнями (подогрев сидений): чем выше уровень, тем насыщеннее оранжевый.
     * Вместе с тремя сегментами под подписью уровень читается с первого взгляда.
     */
    private void applyLevelBackground(int level) {
        if (level == shownLevel) return;
        shownLevel = level;
        float[] mix = {0f, 0.38f, 0.70f, 1f};
        int base = getResources().getColor(surface ? R.color.home_tile_surface : R.color.home_tile, null);
        int hot = getResources().getColor(R.color.home_tile_on_orange, null);
        int normal = blend(base, hot, mix[level]);
        float radius = dp(surface ? 22 : 14);
        android.graphics.drawable.GradientDrawable idle = new android.graphics.drawable.GradientDrawable();
        idle.setColor(normal);
        idle.setCornerRadius(radius);
        android.graphics.drawable.GradientDrawable pressed = new android.graphics.drawable.GradientDrawable();
        pressed.setColor(blend(normal, 0xFFC4B09A, 0.18f));
        pressed.setCornerRadius(radius);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[]{android.R.attr.state_pressed}, pressed);
        states.addState(new int[]{}, idle);
        setBackground(states);
    }

    private static int blend(int from, int to, float f) {
        return (Integer) new android.animation.ArgbEvaluator().evaluate(f, from, to);
    }

    // ---- Анимации ------------------------------------------------------------------------------

    /** Режимы езды и рекуперация оживляют иконку, пока активны. */
    private boolean animatedIcon() {
        if (tile == null) return false;
        return tile.id.startsWith("drive_") || tile.id.startsWith("regen_");
    }

    private void updateAmbient(boolean active) {
        if (!animatedIcon()) {
            wasActive = active;
            rendered = true;
            return;
        }
        if (active && !wasActive && rendered) popIcon();
        if (active) startAmbient();
        else stopAmbient();
        wasActive = active;
        rendered = true;
    }

    /** Короткий «щелчок» иконки при включении режима. */
    private void popIcon() {
        icon.animate().cancel();
        icon.setScaleX(0.7f);
        icon.setScaleY(0.7f);
        icon.animate().scaleX(1f).scaleY(1f).setDuration(380)
                .setInterpolator(new android.view.animation.OvershootInterpolator(2.4f)).start();
    }

    /** Лёгкая бесконечная анимация иконки у включённого режима (у каждого — своя). */
    private void startAmbient() {
        if (ambient != null || tile == null || !isAttachedToWindow()) return;
        android.animation.ObjectAnimator a;
        String id = tile.id;
        if (id.equals("drive_eco")) {
            // Листик покачивается.
            a = android.animation.ObjectAnimator.ofFloat(icon, ROTATION, -7f, 7f);
            a.setDuration(2200);
        } else if (id.equals("drive_comfort")) {
            // Волны плавно плывут.
            a = android.animation.ObjectAnimator.ofFloat(icon, TRANSLATION_X, -dp(3), dp(3));
            a.setDuration(2600);
        } else if (id.equals("drive_sport")) {
            // Молния «дышит» чуть чаще остальных.
            android.animation.PropertyValuesHolder sx =
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_X, 1f, 1.14f);
            android.animation.PropertyValuesHolder sy =
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_Y, 1f, 1.14f);
            a = android.animation.ObjectAnimator.ofPropertyValuesHolder(icon, sx, sy);
            a.setDuration(750);
        } else {
            // Рекуперация: батарея мягко пульсирует.
            android.animation.PropertyValuesHolder sx =
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_X, 1f, 1.08f);
            android.animation.PropertyValuesHolder sy =
                    android.animation.PropertyValuesHolder.ofFloat(SCALE_Y, 1f, 1.08f);
            a = android.animation.ObjectAnimator.ofPropertyValuesHolder(icon, sx, sy);
            a.setDuration(1500);
        }
        a.setStartDelay(450);
        a.setRepeatCount(android.animation.ValueAnimator.INFINITE);
        a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
        a.setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator());
        ambient = a;
        a.start();
    }

    private void stopAmbient() {
        if (ambient != null) {
            ambient.cancel();
            ambient = null;
        }
        icon.setRotation(0f);
        icon.setTranslationX(0f);
        icon.setScaleX(1f);
        icon.setScaleY(1f);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (wasActive && animatedIcon()) startAmbient();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (ambient != null) {
            ambient.cancel();
            ambient = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility != VISIBLE) {
            if (ambient != null) {
                ambient.cancel();
                ambient = null;
            }
        } else if (wasActive && animatedIcon()) {
            startAmbient();
        }
    }
    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}

