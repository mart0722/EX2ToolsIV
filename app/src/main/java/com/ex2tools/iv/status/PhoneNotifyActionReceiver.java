package com.ex2tools.iv.status;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.phone.PhoneMirrorService;

/** Переключает показ уведомлений с телефона с карточки запаса хода на рабочем столе. */
public final class PhoneNotifyActionReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.ex2tools.iv.TOGGLE_PHONE_NOTIFY";

    public static void toggle(Context context) {
        boolean enabled = !Prefs.phoneMirror(context);
        Prefs.setPhoneMirror(context, enabled);
        if (!enabled) PhoneMirrorService.dismissBanner();
        PhoneMirrorService.sync(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) return;
        toggle(context);
    }
}
