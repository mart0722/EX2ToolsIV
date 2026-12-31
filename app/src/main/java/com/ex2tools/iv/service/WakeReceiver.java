package com.ex2tools.iv.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.scenarios.ScenarioService;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.widgets.WidgetUpdateService;

public final class WakeReceiver extends BroadcastReceiver {

    private static long lastWake;

    @Override
    public void onReceive(Context context, Intent intent) {
        long now = System.currentTimeMillis();
        com.ex2tools.iv.plugin.SystemUiPluginInstaller.noteWake(context);
        if (now - lastWake < 1500L) return;
        lastWake = now;

        DriveRegenWatchService.sync(context);
        CabinClimateService.sync(context);
        com.ex2tools.iv.sensor.CabinSensor.get(context).onWake("boot_hu");
        ComfortRestoreService.startIfEnabled(context);
        WindowFollowService.startIfEnabled(context);
        if (Prefs.statusAny(context)) StatusIconService.refresh(context);
        WidgetUpdateService.sync(context);
        ScreenshotButtonService.sync(context);
        TaskManagerButtonService.sync(context);
        com.ex2tools.iv.phone.PhoneMirrorService.sync(context);
        com.ex2tools.iv.media.MediaControlService.sync(context);
        if (!ServiceModeManager.isActive(context) && ScenarioService.hasWakeTrigger(context)) {
            ScenarioService.startWake(context);
        }
        if (!ServiceModeManager.isActive(context)) {
            com.ex2tools.iv.voice.VoiceService.sync(context);
        }
    }
}
