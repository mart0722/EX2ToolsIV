package com.ex2tools.iv.status;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.voice.SystemControls;

public final class BrightnessActionReceiver extends BroadcastReceiver {

    static void cancelReturnIfBrightnessChanged(Context context, int currentValue) {
        if (currentValue < 0 || Prefs.statusBrightnessApplied(context) == 0) return;
        int appliedValue = Prefs.statusBrightnessAppliedValue(context);
        if (appliedValue < 0) {
            // Older versions stored the return flag without the applied brightness.
            appliedValue = SystemControls.percentToBrightnessValue(Prefs.statusBrightnessPct(context));
        }
        if (currentValue != appliedValue) Prefs.clearStatusBrightnessReturn(context);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (!Prefs.statusBrightness(context)) return;
            int currentValue = SystemControls.readBrightnessValue(context);
            cancelReturnIfBrightnessChanged(context, currentValue);
            boolean restoring = Prefs.statusBrightnessApplied(context) != 0;
            int target = Prefs.statusBrightnessNextPct(context);
            if (!SystemControls.setBrightnessPercent(context, target)) {
                LogStore.add(context, "brightness status action could not set " + target + "%");
                return;
            }
            if (restoring) {
                Prefs.clearStatusBrightnessReturn(context);
            } else {
                int current = Math.round(Math.max(0, currentValue) * 100f / 255f);
                Prefs.saveStatusBrightnessReturn(context, current,
                        SystemControls.percentToBrightnessValue(target));
            }
            String message = restoring ? context.getString(R.string.status_brightness_restored)
                    : context.getString(R.string.status_brightness_applied, target);
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            LogStore.add(context, "brightness status action failed: " + t);
        }
    }
}
