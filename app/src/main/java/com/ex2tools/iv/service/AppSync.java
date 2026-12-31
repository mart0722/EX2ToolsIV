package com.ex2tools.iv.service;

import android.content.Context;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.lock.AutoLockService;
import com.ex2tools.iv.scenarios.ScenarioService;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.status.StatusDateSetting;
import com.ex2tools.iv.status.StatusDockSetting;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.status.StatusOrderSetting;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetUpdateService;

/** Синхронизация фоновых сервисов и системных настроек с текущими prefs. */
public final class AppSync {

    private AppSync() {
    }

    public static void sync(Context context) {
        Context app = context.getApplicationContext();
        try {
            com.ex2tools.iv.voice.SteeringKeysService.sync(app);
        } catch (Throwable ignored) {
        }
        try {
            com.ex2tools.iv.voice.VoiceService.sync(app);
        } catch (Throwable ignored) {
        }
        try {
            StatusDateSetting.sync(app);
            StatusDockSetting.sync(app);
            StatusOrderSetting.sync(app);
            // Не переустанавливаем SystemUI-плагин и не убиваем SystemUI автоматически:
            // это меняет PID и вызывает ребут ГУ через вендорский SystemUIHeartbeat.
            StatusIconService.sync(app);
            if (!Prefs.statusAny(app)) {
                StatusIconService.cancelNotifications(app);
            }
            ScreenshotButtonService.sync(app);
            TaskManagerButtonService.sync(app);
            WidgetUpdateService.sync(app);
            OverlayWidgetService.sync(app);
            com.ex2tools.iv.body.WipersOnLockService.sync(app);
            DriveRegenWatchService.sync(app);
            ComfortRestoreService.sync(app);
            AutoLockService.sync(app);
            ScenarioService.sync(app);
            com.ex2tools.iv.journey.JourneyService.sync(app);
            com.ex2tools.iv.service.CabinClimateService.sync(app);
            com.ex2tools.iv.engine.EngineSoundService.sync(app);
            com.ex2tools.iv.service.WindowFollowService.startIfEnabled(app);
            com.ex2tools.iv.webui.WebUiService.sync(app);
            com.ex2tools.iv.tasks.LauncherWhitelistOverlay.syncAsync(app, "sync");
            com.ex2tools.iv.phone.PhoneMirrorService.sync(app);
            com.ex2tools.iv.media.MediaControlService.sync(app);
        } catch (Throwable t) {
            LogStore.add(app, "service sync failed: " + t);
        }
    }

    /**
     * Дополнительные системные переключатели, которые не входят в обычный
     * service sync (применяются после импорта настроек/профиля).
     */
    public static void applySystemToggles(Context context) {
        final Context app = context.getApplicationContext();
        try {
            MicToastSuppressor.apply(app);
        } catch (Throwable t) {
            LogStore.add(app, "apply mic toast failed: " + t);
        }
        try {
            if (Prefs.navFix(app)) NavFixService.start(app);
            else NavFixService.stop(app);
        } catch (Throwable t) {
            LogStore.add(app, "apply navfix failed: " + t);
        }
        try {
            com.ex2tools.iv.widgets.StockLauncherCards.restoreOnStartup(app);
        } catch (Throwable t) {
            LogStore.add(app, "apply launcher cards failed: " + t);
        }
        new Thread(() -> {
            try {
                com.ex2tools.iv.car.Ttl65.apply(app, Prefs.ttl65(app));
            } catch (Throwable t) {
                LogStore.add(app, "apply ttl65 failed: " + t);
            }
        }, "settings-import-system").start();
    }
}
