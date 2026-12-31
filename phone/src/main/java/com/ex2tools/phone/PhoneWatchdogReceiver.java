package com.ex2tools.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Периодически поднимает foreground-сервис, если его сняли с фона. */
public final class PhoneWatchdogReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || !PhonePrefs.enabled(context)) return;
        try {
            PhoneRelayService.start(context);
        } catch (Throwable ignored) {
        }
    }
}
