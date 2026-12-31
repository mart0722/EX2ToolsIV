package com.ex2tools.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** После перезагрузки поднимает канал, если пользователь его не отключал. */
public final class PhoneBootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || !PhonePrefs.enabled(context)) return;
        try {
            PhoneRelayService.start(context);
        } catch (Throwable ignored) {
        }
    }
}
