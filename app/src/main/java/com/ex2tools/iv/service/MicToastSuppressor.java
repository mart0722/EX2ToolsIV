package com.ex2tools.iv.service;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.apps.ConnAdaptorPatch;
import com.ex2tools.iv.apps.PermissionsDialog;

/**
 * Suppresses the CarPlay/Android Auto toast that asks to connect a phone
 * via USB when the steering-wheel microphone key is pressed.
 *
 * <p>The message is a standard Toast posted by {@code com.njda.adapter}.
 * AppOps' {@code TOAST_WINDOW} is the only app-side switch that can block it
 * without modifying the OEM adapter.</p>
 */
public final class MicToastSuppressor {

    private static final String PACKAGE = "com.njda.adapter";
    private static final String OP_TOAST = "android:toast_window";

    private MicToastSuppressor() {
    }

    public static void apply(Context c) {
        Prefs.migrateConnAdaptorSilence(c);
        ConnAdaptorPatch.restoreLegacyIfNeeded(c);
        boolean hide = Prefs.hideMicToast(c);
        boolean ok = PermissionsDialog.setAppOp(c, PACKAGE, OP_TOAST, !hide);
        LogStore.add(c, "mic toast suppression " + (hide ? "on" : "off") + " ok=" + ok);
    }
}
