package com.ex2tools.iv.widgets;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Замена {@link android.widget.TextClock} для использования внутри нашего процесса.
 *
 * TextClock публикует свой тикер через {@code View#getHandler()}. Если runnable
 * срабатывает уже после отвязки view от окна, getHandler() возвращает null и
 * приложение падает с NPE в {@code TextClock$2.run}. С секундами тикер идёт
 * каждую секунду, поэтому гонка ловится почти при каждом запуске.
 *
 * Здесь handler свой: мы снимаем все callbacks в {@link #onDetachedFromWindow()},
 * поэтому падения нет.
 */
public final class SafeClockView extends TextView {

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            updateText();
            long now = System.currentTimeMillis();
            long period = seconds ? 1000L : 60000L;
            handler.postDelayed(this, Math.max(16L, period - now % period));
        }
    };

    private boolean seconds;
    private boolean running;

    public SafeClockView(Context context) {
        super(context);
        updateText();
    }

    public SafeClockView(Context context, AttributeSet attrs) {
        super(context, attrs);
        updateText();
    }

    public SafeClockView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        updateText();
    }

    public void setSeconds(boolean useSeconds) {
        if (seconds == useSeconds) return;
        seconds = useSeconds;
        updateText();
        restartTicker();
    }

    public boolean isSeconds() {
        return seconds;
    }

    private String pattern() {
        return seconds ? "HH:mm:ss" : "HH:mm";
    }

    private void updateText() {
        try {
            setText(new SimpleDateFormat(pattern(), Locale.US).format(new Date()));
        } catch (Throwable ignored) {
        }
    }

    private void restartTicker() {
        handler.removeCallbacks(tick);
        if (running) {
            long now = System.currentTimeMillis();
            long period = seconds ? 1000L : 60000L;
            handler.postDelayed(tick, Math.max(16L, period - now % period));
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        running = true;
        updateText();
        restartTicker();
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
