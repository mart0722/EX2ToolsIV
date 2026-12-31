package com.ex2tools.phone;

import android.app.Notification;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Base64;

import java.io.ByteArrayOutputStream;

/** Ловит уведомления на телефоне и отдаёт в {@link PhoneRelayService}. */
public final class NotifyListenerService extends NotificationListenerService {

    private static final int ICON_SIZE = 96;

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || !PhonePrefs.enabled(this)) return;
        if (!PhoneRelayService.acceptingNotifies()) return;
        if (sbn.getPostTime() + 1500L < PhoneRelayService.onlineSinceMs()) return;
        if (sbn.isOngoing()) return;
        Notification n = sbn.getNotification();
        if (n == null) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle extras = n.extras;
        CharSequence titleCs = extras != null ? extras.getCharSequence(Notification.EXTRA_TITLE) : null;
        CharSequence textCs = extras != null ? extras.getCharSequence(Notification.EXTRA_TEXT) : null;
        if (textCs == null && extras != null) {
            textCs = extras.getCharSequence(Notification.EXTRA_BIG_TEXT);
        }
        String title = titleCs == null ? "" : titleCs.toString().trim();
        String body = textCs == null ? "" : textCs.toString().trim();
        if (title.isEmpty() && body.isEmpty()) return;

        String pkg = sbn.getPackageName();
        if ("com.ex2tools.phone".equals(pkg) || "android".equals(pkg)) return;
        if (!PhonePrefs.notifyAllowed(this, pkg)) return;

        String app = labelOf(pkg);
        String id = String.valueOf(sbn.getId());
        String key = sbn.getKey() != null ? sbn.getKey() : (pkg + ":" + id);
        String icon = iconBase64(pkg);
        String json = RelayProtocol.notifyJson(app, title, body, pkg, id, key, icon);

        Intent i = new Intent(this, PhoneRelayService.class)
                .setAction(PhoneRelayService.ACTION_NOTIFY)
                .putExtra(PhoneRelayService.EXTRA_JSON, json);
        try {
            startForegroundService(i);
        } catch (Throwable t) {
            try {
                startService(i);
            } catch (Throwable ignored) {
            }
        }
    }

    private String labelOf(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
            CharSequence label = pm.getApplicationLabel(ai);
            return label == null ? pkg : label.toString();
        } catch (Throwable t) {
            return pkg == null ? "App" : pkg;
        }
    }

    private String iconBase64(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        try {
            Drawable d = getPackageManager().getApplicationIcon(pkg);
            Bitmap bmp = toBitmap(d, ICON_SIZE);
            if (bmp == null) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            if (!bmp.compress(Bitmap.CompressFormat.PNG, 90, out)) return null;
            return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap toBitmap(Drawable d, int size) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable) {
            Bitmap src = ((BitmapDrawable) d).getBitmap();
            if (src != null && !src.isRecycled()) {
                return Bitmap.createScaledBitmap(src, size, size, true);
            }
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        d.setBounds(0, 0, size, size);
        d.draw(canvas);
        return out;
    }
}
