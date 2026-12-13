package com.ex2tools.iv.service;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.util.AttributeSet;
import android.widget.FrameLayout;
import android.widget.TextClock;
import android.widget.TextView;

/** Both lines share the centre axis; anchor their baselines independently of font metrics. */
public final class ParkingCityInfo extends FrameLayout {
    public ParkingCityInfo(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < getChildCount(); i++) {
            TextView line = (TextView) getChildAt(i);
            int baseline = Math.round((line instanceof TextClock ? 153 : 202) * density);
            line.offsetTopAndBottom(baseline - line.getTop() - line.getBaseline());
        }
    }

    // Draw the stroke first so the normal TextView fill covers its inner half.
    private static void outline(Canvas canvas, TextView line, TextPaint stroke, float widthDp) {
        if (line.getLayout() == null) return;
        stroke.set(line.getPaint());
        stroke.setColor(0x8a07142c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(widthDp * line.getResources().getDisplayMetrics().density);
        CharSequence text = line.getLayout().getText();
        float x = line.getCompoundPaddingLeft() + line.getLayout().getLineLeft(0);
        canvas.drawText(text, 0, text.length(), x, line.getBaseline(), stroke);
    }

    public static final class Clock extends TextClock {
        private final TextPaint stroke = new TextPaint();

        public Clock(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override protected void onDraw(Canvas canvas) {
            outline(canvas, this, stroke, 2.4f);
            super.onDraw(canvas);
        }
    }

    public static final class Outside extends TextView {
        private final TextPaint stroke = new TextPaint();

        public Outside(Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override protected void onDraw(Canvas canvas) {
            outline(canvas, this, stroke, 1.6f);
            super.onDraw(canvas);
        }
    }
}
