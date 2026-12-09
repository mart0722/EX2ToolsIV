package com.ex2tools.iv.status;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.car.hardware.CarPropertyValue;
import android.car.hardware.property.CarPropertyManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.vehicle.VhalGateway;
import com.ex2tools.iv.voice.SystemControls;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public final class StatusIconService extends Service {

    private static final int WATCHDOG_ID = 15030;
    private static final long WIFI_WAKE_DELAY_MS = 3000L;

    private static final int NOTIF_TEMP = 15021;
    private static final int NOTIF_BATTERY = 15020;
    private static final int NOTIF_TOTAL = 15028;
    private static final int NOTIF_TRIP = 15026;
    private static final int NOTIF_WIFI = 15024;
    private static final int NOTIF_BRIGHTNESS = 15022;
    private static final int LEGACY_NOTIF_THEME = 15023;
    private static final int NOTIF_USB_HIDE = 15029;
    private static final int NOTIF_OVERLAY_TOGGLE = 15030;

    private static final int ICON_TEMP = 15;
    private static final int ICON_BATTERY = 97;
    private static final int ICON_TOTAL = 96;
    private static final int ICON_TRIP = 94;
    private static final int ICON_WIFI = 98;
    private static final int ICON_BRIGHTNESS = 99;
    private static final int ICON_USB = 4;
    private static final int ICON_OVERLAY_TOGGLE = 93;

    private static final int RANK_TEMP = 22;
    private static final int RANK_TRIP = 23;
    private static final int RANK_BRIGHTNESS = 30;
    private static final int RANK_WIFI = 31;
    private static final int RANK_BATTERY = 32;
    private static final int RANK_TOTAL = 33;
    private static final int RANK_USB = 34;
    private static final int RANK_OVERLAY_TOGGLE = 35;

    private static final String CHANNEL_TEMP = "central_ex_status_temp";
    private static final String CHANNEL_WIFI = "central_ex_status_wifi";
    private static final String CHANNEL_BRIGHTNESS = "central_ex_status_brightness";

    private static final int WIFI_OFF = 0;
    private static final int WIFI_SEARCHING = 1;
    private static final int WIFI_LEVEL0 = 2;
    private static final int WIFI_LEVEL1 = 3;
    private static final int WIFI_LEVEL2 = 4;
    private static final int WIFI_LEVEL3 = 5;
    private static final int WIFI_LEVEL4 = 6;

    private static final int BAT_GREEN = -14696587;
    private static final int BAT_ORANGE = -30208;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final Map<Integer, Integer> lastRank = new HashMap<>();
    private final java.util.List<PendingStatus> pendingStatus = new java.util.ArrayList<>();
    private boolean batchingStatus;

    private boolean wifiWakeReceiverRegistered;
    private boolean phoneReceiverRegistered;
    private volatile boolean callActive;
    private volatile boolean postHidden;
    private final Runnable wifiAfterWake = () -> WifiAutoBoot.applyOnWake(this);
    private final Runnable wifiAfterIgnition = () -> WifiAutoBoot.applyOnIgnition(this);
    private CarPropertyManager wifiIgnitionManager;
    private boolean ignitionWasOff;
    private final CarPropertyManager.CarPropertyEventCallback wifiIgnitionCallback =
            new CarPropertyManager.CarPropertyEventCallback() {
                @Override
                public void onChangeEvent(CarPropertyValue value) {
                    Boolean powered = Telemetry.decodeIgnitionOn(value);
                    if (powered != null) handler.post(() -> onWifiIgnitionChanged(powered));
                }

                @Override
                public void onErrorEvent(int propertyId, int area) {
                }
            };
    private final BroadcastReceiver wifiWakeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            handler.removeCallbacks(wifiAfterWake);
            if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())
                    && Prefs.statusWifi(context) && Prefs.wifiAutoOnBoot(context)) {
                // Flyme may still turn Wi-Fi off during the first seconds after wake.
                handler.postDelayed(wifiAfterWake, WIFI_WAKE_DELAY_MS);
            }
        }
    };

    private final BroadcastReceiver phoneStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!Prefs.hideStatusIconsDuringCall(StatusIconService.this)) return;
            String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)
                    || TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                enterCall();
            } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
                exitCall();
            }
        }
    };

    private void enterCall() {
        if (callActive) return;
        callActive = true;
        LogStore.add(this, "status icons hidden during call");
        requestUpdate();
    }

    private void exitCall() {
        if (!callActive) return;
        callActive = false;
        LogStore.add(this, "status icons restored after call");
        requestUpdate();
    }

    private boolean isCallActive() {
        try {
            TelephonyManager tm = (TelephonyManager) getSystemService(TELEPHONY_SERVICE);
            return tm != null && tm.getCallState() != TelephonyManager.CALL_STATE_IDLE;
        } catch (Throwable t) {
            return false;
        }
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener callPrefsListener =
            (prefs, key) -> {
                if (!"hide_status_icons_during_call".equals(key)) return;
                if (!Prefs.hideStatusIconsDuringCall(this)) {
                    if (callActive) {
                        callActive = false;
                        requestUpdate();
                    }
                } else if (isCallActive()) {
                    enterCall();
                }
            };

    private boolean brightnessNeedsRepost;
    private Boolean lastBrightnessIncrease;
    private final Runnable refreshBrightness = () -> {
        boolean repost = brightnessNeedsRepost;
        brightnessNeedsRepost = false;
        executor.execute(() -> updateBrightnessIcon(repost));
    };
    private final ContentObserver brightnessObserver = new ContentObserver(handler) {
        @Override
        public void onChange(boolean selfChange) {
            reconcileBrightnessReturn();
            scheduleBrightnessRefresh();
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener brightnessPrefsListener =
            (prefs, key) -> {
                if ("status_brightness_pct".equals(key) || "status_brightness_applied".equals(key)) {
                    scheduleBrightnessRefresh();
                }
            };

    // Батарея обновляется по событию SOC, а не только по таймеру: иначе цифра
    // отстаёт от системной на один процент до трёх секунд.
    private VehicleState state;
    private boolean socSubscribed;
    private long lastBatteryPost;
    private boolean batteryScheduled;
    private final VehicleState.Listener socListener = () -> handler.post(this::onSocChanged);

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            requestUpdate();
            if (Prefs.statusHasPeriodicIcons(StatusIconService.this)
                    || Prefs.hideUsbIcon(StatusIconService.this)) {
                handler.postDelayed(this, Math.max(3, Prefs.intervalSec(StatusIconService.this)) * 1000L);
            }
        }
    };

    public static void start(Context c) {
        start(c, false);
    }

    public static void refresh(Context c) {
        start(c, true);
    }

    private static void start(Context c, boolean repost) {
        try {
            Intent i = new Intent(c, StatusIconService.class);
            i.putExtra("repost", repost);
            ContextCompat.startForegroundService(c, i);
        } catch (Throwable t) {
            LogStore.add(c, "start status icons failed: " + t);
        }
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, StatusIconService.class));
        } catch (Throwable ignored) {
        }
    }

    public static void sync(Context c) {
        if (Prefs.statusAny(c) || Prefs.hideUsbIcon(c)) {
            start(c);
        } else {
            stop(c);
            cancelNotifications(c);
        }
    }

    public static void cancelNotifications(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            for (int id : new int[]{NOTIF_TEMP, NOTIF_BATTERY, NOTIF_TOTAL, NOTIF_TRIP,
                    NOTIF_WIFI, NOTIF_BRIGHTNESS, NOTIF_USB_HIDE, NOTIF_OVERLAY_TOGGLE,
                    LEGACY_NOTIF_THEME, 18020, 18024, 18026, 18028, 18021}) {
                nm.cancel(id);
            }
            for (int base = 16000; base <= 16990; base += 10) {
                nm.cancel(base + 20);
                nm.cancel(base + 24);
                nm.cancel(base + 26);
                nm.cancel(base + 28);
                nm.cancel(base + 21);
            }
        } catch (Throwable ignored) {
        }
    }

    public static void test(Context c) {
        start(c, true);
        Toast.makeText(c, R.string.status_test_posted, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(WATCHDOG_ID, NotificationHelper.status(this));
        createChannels();
        clearOldNotifications();
        cancelAll();
        callActive = Prefs.hideStatusIconsDuringCall(this) && isCallActive();
        if (callActive) cancelNotifications(this);
        startSocWatch();
        IntentFilter wakeFilter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        wakeFilter.addAction(Intent.ACTION_USER_PRESENT);
        wakeFilter.addAction(Intent.ACTION_SCREEN_OFF);
        try {
            ContextCompat.registerReceiver(this, wifiWakeReceiver, wakeFilter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            wifiWakeReceiverRegistered = true;
        } catch (RuntimeException e) {
            LogStore.add(this, "wifi auto: cannot register wake receiver: " + e);
        }
        try {
            ContextCompat.registerReceiver(this, phoneStateReceiver,
                    new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
            phoneReceiverRegistered = true;
        } catch (RuntimeException e) {
            LogStore.add(this, "status: cannot register phone receiver: " + e);
        }
        getContentResolver().registerContentObserver(
                Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS), false, brightnessObserver);
        reconcileBrightnessReturn();
        Prefs.get(this).registerOnSharedPreferenceChangeListener(brightnessPrefsListener);
        Prefs.get(this).registerOnSharedPreferenceChangeListener(callPrefsListener);
        scheduleBrightnessRefresh();
        handler.post(tick);
    }

    /** Подписка на SOC: цифра в статус-баре обновляется сразу, а не раз в 3 секунды. */
    private void startSocWatch() {
        if (socSubscribed || !Prefs.statusBattery(this)) return;
        try {
            state = VehicleState.get();
            if (!state.ensure(this)) return;
            state.subscribe(CarProps.SOC, new int[]{0});
            state.addListener(socListener);
            socSubscribed = true;
            LogStore.add(this, "status: battery follows SOC events");
        } catch (Throwable t) {
            LogStore.add(this, "status: SOC subscribe failed: " + t);
        }
    }

    private void stopSocWatch() {
        if (!socSubscribed) return;
        try {
            state.removeListener(socListener);
            state.unsubscribe(CarProps.SOC, new int[]{0});
        } catch (Throwable ignored) {
        }
        socSubscribed = false;
    }

    private void onSocChanged() {
        if (!Prefs.statusBattery(this) || batteryScheduled) return;
        long now = SystemClock.elapsedRealtime();
        if (now - lastBatteryPost < 400L) return;
        batteryScheduled = true;
        handler.postDelayed(() -> {
            batteryScheduled = false;
            if (!Prefs.statusBattery(this)) return;
            lastBatteryPost = SystemClock.elapsedRealtime();
            try {
                executor.execute(() -> {
                    try {
                        postBattery();
                    } catch (Throwable t) {
                        LogStore.add(this, "battery update error: " + t);
                    }
                });
            } catch (Throwable ignored) {
            }
        }, 100L);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        boolean repost = intent != null && intent.getBooleanExtra("repost", false);
        brightnessNeedsRepost |= repost;
        scheduleBrightnessRefresh();
        startSocWatch();
        syncWifiIgnitionWatch();
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, repost ? 300L : 0L);
        return START_STICKY;
    }

    private void syncWifiIgnitionWatch() {
        if (!Prefs.statusWifi(this) || !Prefs.wifiAutoOnBoot(this)) {
            stopWifiIgnitionWatch();
            return;
        }
        if (wifiIgnitionManager != null) return;
        try {
            VhalGateway gateway = VhalGateway.get();
            if (!gateway.ensure(this)) return;
            CarPropertyManager manager = gateway.cpm();
            ignitionWasOff = Boolean.FALSE.equals(Telemetry.ignitionOn());
            if (manager.registerCallback(wifiIgnitionCallback, CarProps.IGNITION_STATE_VENDOR, 0f)) {
                wifiIgnitionManager = manager;
                Log.i("WifiAutoBoot", "Subscribed to vehicle ignition for Wi-Fi wake");
            }
        } catch (RuntimeException | LinkageError e) {
            LogStore.add(this, "wifi auto: cannot observe ignition: " + e);
        }
    }

    private void onWifiIgnitionChanged(boolean powered) {
        if (wifiIgnitionManager == null) return;
        if (!powered) {
            ignitionWasOff = true;
            handler.removeCallbacks(wifiAfterIgnition);
        } else if (ignitionWasOff) {
            ignitionWasOff = false;
            Log.i("WifiAutoBoot", "Vehicle ignition woke the head unit");
            handler.postDelayed(wifiAfterIgnition, WIFI_WAKE_DELAY_MS);
        }
    }

    private void stopWifiIgnitionWatch() {
        handler.removeCallbacks(wifiAfterIgnition);
        ignitionWasOff = false;
        if (wifiIgnitionManager == null) return;
        CarPropertyManager manager = wifiIgnitionManager;
        wifiIgnitionManager = null;
        try {
            manager.unregisterCallback(wifiIgnitionCallback);
        } catch (RuntimeException e) {
            LogStore.add(this, "wifi auto: cannot remove ignition observer: " + e);
        }
    }

    private void requestUpdate() {
        if (!busy.compareAndSet(false, true)) return;
        executor.execute(() -> {
            try {
                updateInner();
            } catch (Throwable t) {
                LogStore.add(this, "status update error: " + android.util.Log.getStackTraceString(t));
            } finally {
                busy.set(false);
            }
        });
    }

    private void updateInner() {
        if (!Prefs.statusAny(this) && !Prefs.hideUsbIcon(this)) {
            cancelAll();
            stopSelf();
            return;
        }
        startSocWatch();
        pendingStatus.clear();
        batchingStatus = true;
        postHidden = callActive;
        try {
            if (Prefs.statusTemp(this)) {
                postTemp();
            } else {
                cancel(NOTIF_TEMP);
            }
            if (Prefs.statusBattery(this)) {
                postBattery();
            } else {
                cancel(NOTIF_BATTERY);
            }
            if (Prefs.statusTotalKm(this)) {
                postTotal();
            } else {
                cancel(NOTIF_TOTAL);
            }
            if (Prefs.statusTripKm(this)) {
                postTrip();
            } else {
                cancel(NOTIF_TRIP);
            }
            if (Prefs.statusWifi(this)) {
                postWifi();
            } else {
                cancel(NOTIF_WIFI);
            }
            if (Prefs.statusBrightness(this)) {
                updateBrightnessIcon(true);
            } else {
                cancel(NOTIF_BRIGHTNESS);
            }
            if (Prefs.statusOverlayToggle(this)) {
                postOverlayToggle();
            } else {
                cancel(NOTIF_OVERLAY_TOGGLE);
            }
            if (Prefs.hideUsbIcon(this)) {
                boolean wasHidden = postHidden;
                postHidden = true;
                postStatusIcon(NOTIF_USB_HIDE, ICON_USB, RANK_USB,
                        "StatusIcon_Usb", CHANNEL_TEMP,
                        getString(R.string.usb_icon_hide_title), "",
                        transparentIcon(), NotificationHelper.openApp(this));
                postHidden = wasHidden;
            } else {
                cancel(NOTIF_USB_HIDE);
            }
        } finally {
            postHidden = false;
            batchingStatus = false;
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                for (PendingStatus pending : pendingStatus) {
                    nm.notify(pending.id, pending.notification);
                }
            }
            pendingStatus.clear();
        }
    }

    private void postTemp() {
        float value = Telemetry.outsideTemp(this);
        boolean valid = !Float.isNaN(value);
        String formatted = String.format(Locale.US, "%.1f", value);
        String main = valid ? formatted : "?";
        String unit = valid ? "°C" : "";
        int color = -1;
        Icon icon = textIcon(main, unit, color, 10, true, false);
        String text = valid
                ? getString(R.string.status_temp_text, formatted)
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_TEMP, ICON_TEMP, RANK_TEMP,
                "StatusIcon_OutsideTemperature", CHANNEL_TEMP,
                getString(R.string.status_temp_title), text, icon,
                NotificationHelper.openApp(this));
    }

    private void postBattery() {
        int soc = Telemetry.soc(this);
        boolean valid = soc >= 0;
        String main = valid ? String.valueOf(soc) : "?";
        String unit = valid ? "%" : "";
        int color = !valid ? -1 : soc >= 80 ? BAT_GREEN : soc < 20 ? BAT_ORANGE : -1;
        Icon icon = textIcon(main, unit, color, 10, true, false);
        String text = valid
                ? getString(R.string.battery_value, soc)
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_BATTERY, ICON_BATTERY, RANK_BATTERY,
                "StatusIcon_BatteryPercent", CHANNEL_TEMP,
                getString(R.string.status_battery_desc), text, icon,
                NotificationHelper.openApp(this));
    }

    private void postTotal() {
        float odo = Telemetry.odometerKm(this);
        boolean valid = !Float.isNaN(odo);
        String main = valid ? String.valueOf(Math.round(odo)) : "?";
        Icon icon = textIcon(main, "", -1, 2, false, true);
        String text = valid
                ? getString(R.string.status_total_text, Math.round(odo))
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_TOTAL, ICON_TOTAL, RANK_TOTAL,
                "StatusIcon_TotalMileage", CHANNEL_TEMP,
                getString(R.string.status_total_title), text, icon,
                NotificationHelper.openApp(this));
    }

    private void postTrip() {
        float odo = Telemetry.odometerKm(this);
        boolean valid = !Float.isNaN(odo);
        float trip = 0f;
        if (valid) {
            float start = Prefs.tripStartKm(this);
            if (start <= 0f) {
                start = odo;
                Prefs.setTripStartKm(this, start);
            }
            trip = Math.max(0f, odo - start);
        }
        String main = valid ? String.format(Locale.US, "%.1f", trip) : "?";
        Icon icon = textIcon(main, "", -1, 2, false, true);
        String text = valid
                ? getString(R.string.status_trip_text, main)
                : getString(R.string.status_unavailable);
        Intent reset = new Intent(this, TripResetService.class);
        PendingIntent pending = PendingIntent.getForegroundService(this, ICON_TRIP, reset,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_TRIP, ICON_TRIP, RANK_TRIP,
                "StatusIcon_TripMileage", CHANNEL_TEMP,
                getString(R.string.status_trip_title), text, icon, pending);
    }

    private void postWifi() {
        int level = computeWifiLevel();
        Icon icon = Icon.createWithBitmap(wifiBitmap(level));
        String text = level == WIFI_OFF
                ? getString(R.string.status_wifi_off)
                : level == WIFI_SEARCHING
                ? getString(R.string.status_wifi_searching)
                : getString(R.string.status_wifi_on);
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_WIFI,
                new Intent(this, WifiActionReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_WIFI, ICON_WIFI, RANK_WIFI,
                "StatusIcon_WifiApply", CHANNEL_WIFI,
                getString(R.string.status_wifi_title), text, icon, pending);
    }

    private void postOverlayToggle() {
        boolean hidden = Prefs.overlayPinnedHidden(this);
        Icon icon = Icon.createWithBitmap(overlayToggleBitmap(hidden));
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_OVERLAY_TOGGLE,
                new Intent(this, OverlayToggleReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_OVERLAY_TOGGLE, ICON_OVERLAY_TOGGLE, RANK_OVERLAY_TOGGLE,
                "StatusIcon_OverlayToggle", CHANNEL_TEMP,
                getString(R.string.status_overlay_toggle_title),
                getString(hidden ? R.string.status_overlay_toggle_show
                        : R.string.status_overlay_toggle_hide),
                icon, pending);
    }

    private Bitmap overlayToggleBitmap(boolean hidden) {
        int size = dp(56);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(2f, size * 0.06f));
        float cx = size / 2f;
        float cy = size / 2f;
        float rx = size * 0.34f;
        float ry = size * 0.22f;
        canvas.drawOval(new RectF(cx - rx, cy - ry, cx + rx, cy + ry), paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(cx, cy, size * 0.09f, paint);
        if (hidden) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(2f, size * 0.07f));
            canvas.drawLine(cx - rx * 1.15f, cy + ry * 1.25f,
                    cx + rx * 1.15f, cy - ry * 1.25f, paint);
        }
        return bitmap;
    }

    private void reconcileBrightnessReturn() {
        BrightnessActionReceiver.cancelReturnIfBrightnessChanged(this, SystemControls.readBrightnessValue(this));
    }

    private void scheduleBrightnessRefresh() {
        handler.removeCallbacks(refreshBrightness);
        handler.postDelayed(refreshBrightness, 100L);
    }

    private void updateBrightnessIcon(boolean repost) {
        if (!Prefs.statusBrightness(this)) {
            if (lastBrightnessIncrease != null || repost) cancel(NOTIF_BRIGHTNESS);
            lastBrightnessIncrease = null;
            return;
        }

        int nextBrightness = Prefs.statusBrightnessNextPct(this);
        boolean brighter = SystemControls.wouldIncreaseBrightness(this, nextBrightness);
        if (!repost && lastBrightnessIncrease != null && lastBrightnessIncrease == brighter) return;

        Icon icon = Icon.createWithBitmap(brightnessBitmap(brighter));
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_BRIGHTNESS,
                new Intent(this, BrightnessActionReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (postStatusIcon(NOTIF_BRIGHTNESS, ICON_BRIGHTNESS, RANK_BRIGHTNESS,
                "StatusIcon_BrightnessApply", CHANNEL_BRIGHTNESS,
                getString(R.string.status_brightness_title),
                getString(R.string.status_brightness_text), icon, pending)) {
            lastBrightnessIncrease = brighter;
        }
    }

    private Icon transparentIcon() {
        return Icon.createWithBitmap(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888));
    }

    private boolean postStatusIcon(int notifId, int iconId, int rank, String describe,
                                String channel, String title, String text,
                                Icon icon, PendingIntent pending) {
        if (callActive && !postHidden) return false;
        Integer previous = lastRank.get(notifId);
        if (previous != null && previous != rank) cancel(notifId);
        lastRank.put(notifId, rank);
        try {
            Notification notification = new Notification.Builder(this, channel)
                    .setSmallIcon(icon)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setContentIntent(pending)
                    .setOngoing(true)
                    .setShowWhen(false)
                    .build();
            Bundle bundle = notification.extras;
            bundle.putBoolean("flag_status_icon_notification", true);
            bundle.putInt("flag_status_icon_id", iconId);
            bundle.putString("flag_status_icon_describe", describe);
            bundle.putParcelable("flag_status_icon_icon", icon);
            bundle.putParcelable("flag_status_icon_pressed_icon", icon);
            bundle.putBoolean("flag_status_icon_hide", postHidden);
            bundle.putInt("flag_status_icon_rank", rank);
            bundle.putInt("flag_status_icon_space_x", 1);
            bundle.putBoolean("flag_status_icon_is_pick_on", false);
            bundle.putInt("flag_status_icon_specific_width", 0);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            LogStore.add(this, "status " + describe + " notif=" + notifId
                    + " icon=" + iconId + " rank=" + rank + " text=" + text
                    + (postHidden ? " hide" : ""));
            if (batchingStatus) {
                pendingStatus.add(new PendingStatus(notifId, notification));
                return true;
            }
            if (nm == null) return false;
            nm.notify(notifId, notification);
            return true;
        } catch (Throwable t) {
            LogStore.add(this, "status icon " + describe + " failed: " + t);
            return false;
        }
    }

    private void createChannels() {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm == null) return;
            createChannel(nm, CHANNEL_TEMP, getString(R.string.status_channel_temp));
            createChannel(nm, CHANNEL_WIFI, getString(R.string.status_channel_wifi));
            createChannel(nm, CHANNEL_BRIGHTNESS, getString(R.string.status_channel_brightness));
        } catch (Throwable t) {
            LogStore.add(this, "status channels failed: " + t);
        }
    }

    private void createChannel(NotificationManager nm, String id, String name) {
        NotificationChannel channel = new NotificationChannel(id, name, NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        nm.createNotificationChannel(channel);
    }

    private int computeWifiLevel() {
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm == null || !wm.isWifiEnabled()) return WIFI_OFF;
            ConnectivityManager cm = (ConnectivityManager) getApplicationContext()
                    .getSystemService(CONNECTIVITY_SERVICE);
            NetworkInfo info = cm == null ? null : cm.getNetworkInfo(ConnectivityManager.TYPE_WIFI);
            if (info == null || !info.isConnected()) return WIFI_SEARCHING;
            WifiInfo wifiInfo = wm.getConnectionInfo();
            if (wifiInfo == null) return WIFI_LEVEL4;
            int rssi = wifiInfo.getRssi();
            if (rssi <= -100 || rssi >= 0) return WIFI_SEARCHING;
            int level = WifiManager.calculateSignalLevel(rssi, 5);
            if (level == 0) return WIFI_LEVEL0;
            if (level == 1) return WIFI_LEVEL1;
            if (level == 2) return WIFI_LEVEL2;
            if (level == 3) return WIFI_LEVEL3;
            return WIFI_LEVEL4;
        } catch (Throwable t) {
            return WIFI_OFF;
        }
    }

    private Bitmap wifiBitmap(int level) {
        float base = 36f * getResources().getDisplayMetrics().density;
        int size = Math.max((int) (base / 0.61f), 1);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float center = size / 2f;
        float dotY = center + 0.3f * base;
        int active = level == WIFI_LEVEL1 ? 1 : level == WIFI_LEVEL2 ? 2
                : level == WIFI_LEVEL3 ? 3 : level == WIFI_LEVEL4 ? 4 : 0;
        int dotColor = level == WIFI_OFF ? Color.argb(140, 255, 255, 255)
                : level == WIFI_SEARCHING ? -7829368 : -1;
        boolean connected = level >= WIFI_LEVEL1 && level <= WIFI_LEVEL4;

        Paint paint = new Paint(1);
        paint.setColor(dotColor);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(center, dotY, 0.07f * base, paint);

        paint = new Paint(1);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(0.075f * base);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 1; i < 5; i++) {
            float radius = (i * 0.105f + 0.1f) * base;
            RectF rect = new RectF(center - radius, dotY - radius, center + radius, dotY + radius);
            paint.setColor(connected && i <= active
                    ? Color.WHITE
                    : Color.argb(70, 255, 255, 255));
            canvas.drawArc(rect, 215f, 110f, false, paint);
        }
        return bitmap;
    }

    private Bitmap brightnessBitmap(boolean brighter) {
        Drawable symbol = getDrawable(brighter ? R.drawable.status_brightness_moon
                : R.drawable.status_brightness_sun);
        int size = dp(56);
        int inset = (size - dp(36)) / 2;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        symbol.setBounds(inset, inset, size - inset, size - inset);
        symbol.draw(new Canvas(bitmap));
        return bitmap;
    }

    private Icon textIcon(String main, String unit, int color, int padHdp,
                          boolean useFloor, boolean kmFloor) {
        Paint paint = new Paint(129);
        paint.setColor(color);
        paint.setTypeface(Typeface.DEFAULT);
        float base = dp(56);
        float small = base * 0.82f;
        paint.setTextSize(base);
        float mainWidth = paint.measureText(main);
        Paint.FontMetrics metrics = paint.getFontMetrics();
        float textHeight = metrics.descent - metrics.ascent;
        float unitWidth = 0f;
        float gap = 0f;
        if (unit != null && !unit.isEmpty()) {
            paint.setTextSize(small);
            unitWidth = paint.measureText(unit);
            gap = dp(3);
        }
        int height = Math.max((int) (textHeight / 0.61f), 1);
        int pad = dp(padHdp);
        int contentWidth = (int) (mainWidth + gap + unitWidth) + pad * 2;
        int reference = kmFloor ? referenceWidthKm() : useFloor ? referenceWidth() : 0;
        int width = Math.max(Math.max(contentWidth, reference), 1);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        float baseline = ((height - textHeight) / 2f) - metrics.ascent;
        float left = Math.max((width - contentWidth) / 2f, 0f);
        paint.setTextSize(base);
        canvas.drawText(main, pad + left, baseline, paint);
        if (unit != null && !unit.isEmpty()) {
            paint.setTextSize(small);
            canvas.drawText(unit, pad + left + mainWidth + gap, baseline, paint);
        }
        return Icon.createWithBitmap(bitmap);
    }

    private int referenceWidthKm() {
        Paint paint = new Paint(129);
        paint.setTypeface(Typeface.DEFAULT);
        paint.setTextSize(dp(56));
        return ((int) paint.measureText("99999")) + dp(2) * 2;
    }

    private int referenceWidth() {
        Paint paint = new Paint(129);
        paint.setTypeface(Typeface.DEFAULT);
        float base = dp(56);
        float small = base * 0.82f;
        float gap = dp(3);
        int pad = dp(10);
        float cold = widthFor(paint, base, small, gap, "-40", "°C");
        float hot = widthFor(paint, base, small, gap, "100", "%");
        return (int) Math.max(cold, hot) + pad * 2;
    }

    private float widthFor(Paint paint, float base, float small, float gap,
                           String main, String unit) {
        paint.setTextSize(base);
        float mainWidth = paint.measureText(main);
        paint.setTextSize(small);
        return mainWidth + gap + paint.measureText(unit);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void cancel(int id) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(id);
        } catch (Throwable ignored) {
        }
        lastRank.remove(id);
    }

    private void cancelAll() {
        cancel(NOTIF_TEMP);
        cancel(NOTIF_BATTERY);
        cancel(NOTIF_TOTAL);
        cancel(NOTIF_TRIP);
        cancel(NOTIF_WIFI);
        cancel(NOTIF_BRIGHTNESS);
        cancel(NOTIF_USB_HIDE);
        cancel(NOTIF_OVERLAY_TOGGLE);
    }

    private void clearOldNotifications() {
        for (int id : new int[]{LEGACY_NOTIF_THEME, 18020, 18024, 18026, 18028, 18021}) cancel(id);
        for (int base = 16000; base <= 16990; base += 10) {
            cancel(base + 20);
            cancel(base + 24);
            cancel(base + 26);
            cancel(base + 28);
            cancel(base + 21);
        }
    }

    @Override
    public void onDestroy() {
        stopWifiIgnitionWatch();
        if (wifiWakeReceiverRegistered) unregisterReceiver(wifiWakeReceiver);
        if (phoneReceiverRegistered) unregisterReceiver(phoneStateReceiver);
        getContentResolver().unregisterContentObserver(brightnessObserver);
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(brightnessPrefsListener);
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(callPrefsListener);
        handler.removeCallbacksAndMessages(null);
        stopSocWatch();
        executor.shutdownNow();
        cancelAll();
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private static final class PendingStatus {
        final int id;
        final Notification notification;

        PendingStatus(int id, Notification notification) {
            this.id = id;
            this.notification = notification;
        }
    }
}
