package com.ex2tools.iv.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.widget.FrameLayout;

/**
 * Контейнер окна навигатора.
 *
 * <ul>
 *   <li>Жесты внутри него (панорамирование, масштаб карты) не должны перелистывать
 *   страницы лаунчера, поэтому с первого касания запрещаем родителям (ViewPager2)
 *   перехватывать события. Страницы листаются по виджетам и точкам.</li>
 *   <li>ActivityView на этой версии Android — это SurfaceView: он не обрезается
 *   clipToOutline. Окно вставлено с отступом {@link #BEZEL_DP}; поверх — рамка со
 *   скруглённым вырезом и непрозрачные уголки, закрывающие квадрат карты.</li>
 *   <li>Сам слот обязан быть скруглённым (outline + rounded background): иначе
 *   прямоугольный {@code home_nav_placeholder} торчит острыми углами за рамкой.</li>
 * </ul>
 */
public class NavSlotLayout extends FrameLayout {

    /** Толщина рамки вокруг окна навигатора, dp. */
    public static final float BEZEL_DP = 8f;
    private static final float OUTER_RADIUS_DP = 22f;
    private static final float INNER_RADIUS_DP = 14f;

    private final Paint bezelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bezelPath = new Path();
    private final Paint cornerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cornerPath = new Path();
    private final RectF rect = new RectF();
    private float outerRadiusPx;

    public NavSlotLayout(Context context) {
        super(context);
        init();
    }

    public NavSlotLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public NavSlotLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        bezelPaint.setColor(getContext().getColor(com.ex2tools.iv.R.color.home_card));
        bezelPaint.setStyle(Paint.Style.FILL);
        // Рамка полупрозрачная, как карточки. Но в четырёх уголках у окна навигатора под рамкой
        // лежит его квадратный угол — их закрываем непрозрачным цветом (≈ стекло поверх обоев).
        cornerPaint.setColor(getContext().getColor(com.ex2tools.iv.R.color.home_nav_corner));
        cornerPaint.setStyle(Paint.Style.FILL);
        setWillNotDraw(false);
        outerRadiusPx = OUTER_RADIUS_DP * getResources().getDisplayMetrics().density;
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), outerRadiusPx);
            }
        });
        setClipToOutline(true);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        float d = getResources().getDisplayMetrics().density;
        float outer = OUTER_RADIUS_DP * d;
        outerRadiusPx = outer;
        float inner = INNER_RADIUS_DP * d;
        float inset = BEZEL_DP * d;
        invalidateOutline();
        bezelPath.reset();
        bezelPath.setFillType(Path.FillType.EVEN_ODD);
        rect.set(0, 0, w, h);
        bezelPath.addRoundRect(rect, outer, outer, Path.Direction.CW);
        rect.set(inset, inset, w - inset, h - inset);
        bezelPath.addRoundRect(rect, inner, inner, Path.Direction.CW);

        // Уголки между углом окна навигатора и дугой внутреннего выреза.
        float l = inset;
        float t = inset;
        float r = w - inset;
        float b = h - inset;
        float k = inner;
        cornerPath.reset();
        cornerPath.moveTo(l, t);
        cornerPath.lineTo(l + k, t);
        rect.set(l, t, l + 2 * k, t + 2 * k);
        cornerPath.arcTo(rect, 270, -90, false);
        cornerPath.close();
        cornerPath.moveTo(r, t);
        cornerPath.lineTo(r, t + k);
        rect.set(r - 2 * k, t, r, t + 2 * k);
        cornerPath.arcTo(rect, 0, -90, false);
        cornerPath.close();
        cornerPath.moveTo(r, b);
        cornerPath.lineTo(r - k, b);
        rect.set(r - 2 * k, b - 2 * k, r, b);
        cornerPath.arcTo(rect, 90, -90, false);
        cornerPath.close();
        cornerPath.moveTo(l, b);
        cornerPath.lineTo(l, b - k);
        rect.set(l, b - 2 * k, l + 2 * k, b);
        cornerPath.arcTo(rect, 180, -90, false);
        cornerPath.close();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        canvas.drawPath(bezelPath, bezelPaint);
        canvas.drawPath(cornerPath, cornerPaint);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            disallow(true);
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            disallow(false);
        }
        return super.dispatchTouchEvent(ev);
    }

    private void disallow(boolean value) {
        ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(value);
    }
}
