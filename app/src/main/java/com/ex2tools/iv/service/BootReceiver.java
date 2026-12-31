package com.ex2tools.iv.service;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.UserManager;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.status.WifiAutoBoot;
import com.ex2tools.iv.widgets.StockLauncherCards;

public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        LogStore.add(context, "boot receiver: " + action);
        com.ex2tools.iv.plugin.SystemUiPluginInstaller.noteWake(context);

        boolean userUnlocked = isUserUnlocked(context);
        if (userUnlocked) StockLauncherCards.restoreOnStartup(context);

        ServiceModeManager.onBoot(context);
        MicToastSuppressor.apply(context);
        if (Prefs.navFix(context)) NavFixService.start(context);
        if (Prefs.ttl65(context)) {
            new Thread(() -> com.ex2tools.iv.car.Ttl65.applyOnBoot(context),
                    "ttl65-boot").start();
        }
        if (ServiceModeManager.isActive(context)) {
            LogStore.add(context, "boot: service mode active, user services stay hidden");
            return;
        }

        com.ex2tools.iv.voice.SteeringKeysService.sync(context);
        DriveRegenWatchService.sync(context);
        com.ex2tools.iv.media.MediaControlService.sync(context);
        com.ex2tools.iv.phone.PhoneMirrorService.sync(context);
        com.ex2tools.iv.service.CabinClimateService.sync(context);
        com.ex2tools.iv.sensor.CabinSensor.get(context).onWake("boot");
        com.ex2tools.iv.engine.EngineSoundService.sync(context);
        com.ex2tools.iv.webui.WebUiService.sync(context);
        ComfortRestoreService.startIfEnabled(context);
        WindowFollowService.startIfEnabled(context);
        com.ex2tools.iv.lock.AutoLockService.sync(context);
        com.ex2tools.iv.status.StatusDateSetting.sync(context);
        com.ex2tools.iv.status.StatusDockSetting.sync(context);
        com.ex2tools.iv.status.StatusOrderSetting.sync(context);
        try {
            StatusIconService.sync(context);
        } catch (Throwable t) {
            LogStore.add(context, "status icons sync failed: " + t);
        }
        try {
            com.ex2tools.iv.journey.JourneyService.sync(context);
        } catch (Throwable t) {
            LogStore.add(context, "journey sync failed: " + t);
        }
        ScreenshotButtonService.sync(context);
        com.ex2tools.iv.tasks.TaskManagerButtonService.sync(context);
        if (userUnlocked) {
            if (isBootAction(action)) WifiAutoBoot.applyOnBoot(context);
            com.ex2tools.iv.body.WipersOnLockService.sync(context);
            com.ex2tools.iv.widgets.WidgetUpdateService.sync(context);
            com.ex2tools.iv.widgets.OverlayWidgetService.sync(context);
            com.ex2tools.iv.scenarios.ScenarioService.startBoot(context);
            if (Prefs.rvcBlackBackground(context)) {
                com.ex2tools.iv.car.RvcBlackBackground.scheduleBootRetries(context);
            }
            if (Prefs.hvacDigital(context)) {
                com.ex2tools.iv.car.HvacDigitalPatch.scheduleBootRetries(context);
            }
            if (Prefs.videoDriver(context)) {
                com.ex2tools.iv.car.VideoDriver.scheduleBootRetries(context);
            }
            com.ex2tools.iv.media.MediaBridgeService.sync(context);
            com.ex2tools.iv.voice.VoiceService.sync(context);
            com.ex2tools.iv.webui.WebUiService.sync(context);
            com.ex2tools.iv.tasks.LauncherWhitelistOverlay.syncAsync(context, "boot");
        } else {
            LogStore.add(context, "boot: user locked, widget sync deferred");
        }
    }

    private static boolean isBootAction(String action) {
        return Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_USER_UNLOCKED.equals(action)
                || "android.intent.action.ACTION_BOOT_HU".equals(action);
    }

    private static boolean isUserUnlocked(Context context) {
        try {
            UserManager um = (UserManager) context.getSystemService(Context.USER_SERVICE);
            return um == null || um.isUserUnlocked();
        } catch (Throwable t) {
            return true;
        }
    }
}


