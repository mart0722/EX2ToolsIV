package com.ex2tools.iv.service;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.widget.ImageView;

import com.ex2tools.iv.R;

import java.util.Random;

final class SnowCityView extends ImageView {
    private static final int FLAKES_PER_LAYER = 48;
    // Inside the window frames on the 1000 × 563 reference image.
    private static final int[][] WINDOW_BOUNDS = {
            {87, 181, 111, 207},
            {468, 217, 490, 233},
            {550, 255, 566, 271},
            {654, 332, 670, 348},
            {816, 252, 837, 269},
            {892, 252, 908, 269},
            {979, 213, 995, 230}
    };
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Drawable geelyEx2;
    private final float[] snowX = new float[2 * FLAKES_PER_LAYER];
    private final float[] snowY = new float[snowX.length];
    private final float[] variation = new float[snowX.length];
    private long startedAt;
    private boolean animating;

    SnowCityView(Context context) {
        super(context);
        geelyEx2 = context.getDrawable(R.drawable.snow_geely_ex2);
        geelyEx2.setBounds(0, 0, geelyEx2.getIntrinsicWidth(), geelyEx2.getIntrinsicHeight());
        setBackgroundColor(Color.BLACK);
        setScaleType(ScaleType.CENTER_CROP);
        setImageResource(R.drawable.parking_snow_city);
        Random random = new Random(41);
        for (int i = 0; i < snowX.length; i++) {
            snowX[i] = random.nextFloat();
            snowY[i] = random.nextFloat();
            variation[i] = random.nextFloat();
        }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        animating = visible;
        if (visible) invalidate();
    }

    void stopAnimation() {
        animating = false;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Drawable background = getDrawable();
        if (background == null || getWidth() == 0 || getHeight() == 0) return;
        long now = SystemClock.uptimeMillis();
        if (startedAt == 0) startedAt = now;
        long elapsed = now - startedAt;
        float scale = SnowCityMotion.cover(getWidth(), getHeight(),
                background.getIntrinsicWidth(), background.getIntrinsicHeight());
        float width = background.getIntrinsicWidth() * scale;
        float height = background.getIntrinsicHeight() * scale;
        canvas.save();
        canvas.translate((getWidth() - width) / 2f, (getHeight() - height) / 2f);
        canvas.clipRect(0, 0, width, height * 0.9f);
        drawWindows(canvas, width / 1000f, height / 563f, elapsed);
        drawCar(canvas, width, height, SnowCityMotion.carX(elapsed));
        drawSnow(canvas, width, height, elapsed);
        canvas.restore();
        if (animating) postInvalidateDelayed(33);
    }

    private void drawWindows(Canvas canvas, float scaleX, float scaleY, long elapsed) {
        for (int i = 0; i < WINDOW_BOUNDS.length; i++) {
            float light = SnowCityMotion.windowLight(i, elapsed);
            if (light == 0f) continue;
            int[] bounds = WINDOW_BOUNDS[i];
            float left = bounds[0] * scaleX;
            float top = bounds[1] * scaleY;
            float right = bounds[2] * scaleX;
            float bottom = bounds[3] * scaleY;
            float center = (left + right) / 2f;
            paint.setColor(Color.argb(Math.round(34 * light), 255, 172, 92));
            canvas.drawRoundRect(left - 2 * scaleX, top - 2 * scaleY,
                    right + 2 * scaleX, bottom + 2 * scaleY, 3 * scaleX, 3 * scaleY, paint);
            paint.setColor(Color.argb(Math.round(207 * light), 255, 191, 110));
            canvas.drawRect(left, top, center - scaleX, bottom, paint);
            paint.setColor(Color.argb(Math.round(224 * light), 255, 211, 135));
            canvas.drawRect(center + scaleX, top, right, bottom, paint);
        }
    }

    private void drawSnow(Canvas canvas, float width, float height, long elapsed) {
        for (int i = 0; i < snowX.length; i++) {
            boolean near = i >= FLAKES_PER_LAYER;
            float speed = (near ? 0.17f : 0.075f) * (0.75f + variation[i] * 0.5f);
            float x = SnowCityMotion.fall(snowX[i], speed * 0.18f, elapsed) * width;
            float y = SnowCityMotion.fall(snowY[i], speed, elapsed) * height * 0.9f;
            float radius = Math.max(0.65f, height * (near ? 0.003f : 0.0016f));
            paint.setColor(near ? 0xa8eff6ff : 0x64dbeaff);
            canvas.drawCircle(x, y, radius * (0.75f + variation[i] * 0.5f), paint);
        }
    }

    private void drawCar(Canvas canvas, float width, float height, float position) {
        if (Float.isNaN(position)) return;
        float x = width * position;
        float road = height * 0.806f;
        float length = width * 0.105f;
        float scale = length / geelyEx2.getIntrinsicWidth();
        float carHeight = geelyEx2.getIntrinsicHeight() * scale;
        paint.setColor(0x58101928);
        canvas.drawOval(x + length * 0.05f, road - carHeight * 0.07f,
                x + length * 0.99f, road + carHeight * 0.07f, paint);
        paint.setColor(0x26ffdc93);
        canvas.drawOval(x + length * 0.94f, road - carHeight * 0.12f,
                x + length * 1.37f, road + carHeight * 0.07f, paint);
        canvas.save();
        canvas.translate(x, road - carHeight);
        canvas.scale(scale, scale);
        geelyEx2.draw(canvas);
        canvas.restore();
    }
}
