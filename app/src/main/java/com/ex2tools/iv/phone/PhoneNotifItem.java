package com.ex2tools.iv.phone;

import android.graphics.Bitmap;

/** Одна запись зеркалирования уведомления с телефона. */
public final class PhoneNotifItem {

    public final String app;
    public final String title;
    public final String body;
    public final String time;
    public final String initial;
    /** Иконка приложения с телефона; может быть null. */
    public final Bitmap icon;

    public PhoneNotifItem(String app, String title, String body, String time) {
        this(app, title, body, time, null);
    }

    public PhoneNotifItem(String app, String title, String body, String time, Bitmap icon) {
        this.app = app;
        this.title = title;
        this.body = body;
        this.time = time;
        this.initial = initialOf(app);
        this.icon = icon;
    }

    private static String initialOf(String app) {
        if (app == null || app.isEmpty()) return "?";
        return app.substring(0, 1).toUpperCase();
    }
}
