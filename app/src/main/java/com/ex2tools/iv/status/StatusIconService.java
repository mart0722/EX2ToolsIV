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

    private static final int WATCHDOG_ID = 15000;
    private static final long WIFI_WAKE_DELAY_MS = 3000L;

    private static final int NOTIF_TEMP = 15021;
    private static final int NOTIF_BATTERY = 15020;
    private static final int NOTIF_TOTAL = 15028;
    private static final int NOTIF_TRIP = 15026;
    private static final int NOTIF_WIFI = 15024;
    private static final int NOTIF_BRIGHTNESS = 15022;
    private static final int NOTIF_AUX12V = 15025;
    private static final int LEGACY_NOTIF_THEME = 15023;
    // test5 posted the date as a status icon; the clock date is now drawn by
    // the SystemUI plugin instead, so only the cleanup id remains.
    private static final int LEGACY_NOTIF_DATE = 15027;
    private static final int NOTIF_USB_HIDE = 15029;
    private static final int NOTIF_OVERLAY_TOGGLE = 15030;
    private static final int NOTIF_CPU = 15031;
    private static final int NOTIF_SPLIT = 15032;

    // Fixed icon ids, kept in our own range (outside stock Geely/Flyme ids).
    private static final int ICON_TEMP = 15;
    private static final int ICON_BATTERY = 97;
    private static final int ICON_TOTAL = 96;
    private static final int ICON_TRIP = 94;
    private static final int ICON_WIFI = 98;
    private static final int ICON_BRIGHTNESS = 99;
    private static final int ICON_AUX12V = 95;
    private static final int ICON_USB = 4;
    private static final int ICON_OVERLAY_TOGGLE = 93;
    private static final int ICON_CPU = 92;
    private static final int ICON_SPLIT = 91;
    private static final int CPU_WIDTH_DP = 116;

    // Stable rank slots for the user-ordered status icons. Slots 24..26 belong
    // to stock icons (charging/authority/usb), so they are intentionally skipped.
    private static final int[] RANK_POOL = {
            22, 23, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38
    };
    private static final int RANK_USB = 40;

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

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private final Map<Integer, Integer> lastRank = new HashMap<>();
    private final Map<Integer, String> lastSig = new HashMap<>();
    private final java.util.List<PendingStatus> pendingStatus = new java.util.ArrayList<>();
    private boolean batchingStatus;
    private volatile boolean forceRepost;
    private int tickCount;

    private boolean wifiWakeReceiverRegistered;
    private boolean phoneReceiverRegistered;
    private volatile boolean callActive;
    private volatile boolean postHidden;
    private final Runnable wifiAfterWake = () -> WifiAutoBoot.applyOnWake(this);
    private final Runnable wifiAfterIgnition = () -> WifiAutoBoot.applyOnIgnition(this);
    private CarPropertyManager wifiIgnitionManager;
    private boolean ignitionWasOff;
    private Object wifiIgnitionCallback;

    private CarPropertyManager.CarPropertyEventCallback wifiIgnitionCallback() {
        Object local = wifiIgnitionCallback;
        if (local instanceof CarPropertyManager.CarPropertyEventCallback) {
            return (CarPropertyManager.CarPropertyEventCallback) local;
        }
        CarPropertyManager.CarPropertyEventCallback created =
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
        wifiIgnitionCallback = created;
        return created;
    }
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
    private Object state;
    private boolean socSubscribed;
    private long lastBatteryPost;
    private boolean batteryScheduled;
    private Object socListener;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // SystemUI may be recreated (theme, date plugin restart, crash). In that
            // case old notifications are not enough; repost all custom icons
            // periodically as well as immediately on any sync.
            if (++tickCount % 4 == 0) forceRepost = true;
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
            StatusOrderSetting.sync(c);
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
        try {
            if (Prefs.statusAny(c) || Prefs.hideUsbIcon(c)) {
                start(c, true);
            } else {
                stop(c);
                cancelNotifications(c);
            }
        } catch (Throwable t) {
            LogStore.add(c, "status icons sync failed: " + t);
        }
    }

    public static void cancelNotifications(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            for (int id : new int[]{NOTIF_TEMP, NOTIF_BATTERY, NOTIF_TOTAL, NOTIF_TRIP,
                    NOTIF_WIFI, NOTIF_BRIGHTNESS, NOTIF_AUX12V, LEGACY_NOTIF_DATE, NOTIF_USB_HIDE,
                    NOTIF_OVERLAY_TOGGLE, NOTIF_CPU, NOTIF_SPLIT, LEGACY_NOTIF_THEME, 18020, 18024, 18026, 18028, 18021}) {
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
        try {
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor(Settings.System.SCREEN_BRIGHTNESS_MODE), false, brightnessObserver);
            getContentResolver().registerContentObserver(
                    Settings.System.getUriFor("dim_screen"), false, brightnessObserver);
        } catch (Throwable ignored) {
        }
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
            VehicleState vehicle = VehicleState.get();
            state = vehicle;
            if (!vehicle.ensure(this)) return;
            if (socListener == null) {
                socListener = (VehicleState.Listener) () -> handler.post(this::onSocChanged);
            }
            vehicle.subscribe(CarProps.SOC, new int[]{0});
            vehicle.addListener((VehicleState.Listener) socListener);
            socSubscribed = true;
            LogStore.add(this, "status: battery follows SOC events");
        } catch (Throwable t) {
            LogStore.add(this, "status: SOC subscribe failed: " + t);
        }
    }

    private void stopSocWatch() {
        if (!socSubscribed) return;
        try {
            VehicleState vehicle = (VehicleState) state;
            vehicle.removeListener((VehicleState.Listener) socListener);
            vehicle.unsubscribe(CarProps.SOC, new int[]{0});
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
        // Every start/sync must refresh the notification payloads: SystemUI can
        // drop or cache custom top-bar icons, and unchanged signatures would
        // otherwise keep them missing until some unrelated setting changes.
        forceRepost = true;
        brightnessNeedsRepost |= repost;
        scheduleBrightnessRefresh();
        startSocWatch();
        syncWifiIgnitionWatch();
        WifiAutoBoot.sync(this);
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
            if (manager.registerCallback(wifiIgnitionCallback(), CarProps.IGNITION_STATE_VENDOR, 0f)) {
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
            if (wifiIgnitionCallback instanceof CarPropertyManager.CarPropertyEventCallback) {
                manager.unregisterCallback(
                        (CarPropertyManager.CarPropertyEventCallback) wifiIgnitionCallback);
            }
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
        if (forceRepost) {
            lastSig.clear();
            forceRepost = false;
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
            cancel(LEGACY_NOTIF_DATE);
            if (Prefs.statusBattery(this)) {
                postBattery();
            } else {
                cancel(NOTIF_BATTERY);
            }
            if (Prefs.statusAux12v(this)) {
                postAux12v();
            } else {
                cancel(NOTIF_AUX12V);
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
            if (Prefs.statusCpu(this)) {
                postCpu();
            } else {
                cancel(NOTIF_CPU);
            }
            if (Prefs.statusSplit(this)) {
                postSplit();
            } else {
                cancel(NOTIF_SPLIT);
            }
            if (Prefs.hideUsbIcon(this)) {
                boolean wasHidden = postHidden;
                postHidden = true;
                postStatusIcon(NOTIF_USB_HIDE, ICON_USB, RANK_USB,
                        "StatusIcon_Usb", CHANNEL_TEMP,
                        getString(R.string.usb_icon_hide_title), "",
                        transparentIcon(), NotificationHelper.openApp(this), "usb");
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

    /** Stable rank slots; 24..26 belong to stock icons (charge/authority/usb). */
    /** Stable rank pool; index in the user's order gives the position. */
    private int rankFor(String key) {
        java.util.List<String> order = Prefs.statusOrder(this);
        int index = order.indexOf(key);
        if (index < 0) index = 0;
        return RANK_POOL[Math.min(index, RANK_POOL.length - 1)];
    }

    private void postTemp() {
        float value = Telemetry.outsideTemp(this);
        boolean valid = !Float.isNaN(value);
        String formatted = String.format(Locale.US, "%.1f", value);
        String main = valid ? formatted : "?";
        String unit = valid ? "°C" : "";
        Icon icon = StatusIconPainter.text(main, unit);
        String text = valid
                ? getString(R.string.status_temp_text, formatted)
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_TEMP, ICON_TEMP, rankFor("temp"),
                "StatusIcon_OutsideTemperature", CHANNEL_TEMP,
                getString(R.string.status_temp_title), text, icon,
                NotificationHelper.openApp(this), main);
    }

    private void postBattery() {
        int soc = Telemetry.soc(this);
        float raw = Prefs.statusBatteryTenths(this) ? Telemetry.socRaw(this) : Float.NaN;
        boolean tenths = !Float.isNaN(raw);
        boolean valid = tenths || soc >= 0;
        float value = tenths ? raw : soc;
        String main;
        if (!valid) main = "?";
        else if (tenths) main = String.format(Locale.US, "%.1f", raw);
        else main = String.valueOf(soc);
        String unit = valid ? "%" : "";
        Icon icon = StatusIconPainter.text(main, unit);
        String text;
        if (!valid) text = getString(R.string.status_unavailable);
        else if (tenths) text = getString(R.string.status_battery_tenths_text, main);
        else text = getString(R.string.battery_value, soc);
        postStatusIcon(NOTIF_BATTERY, ICON_BATTERY, rankFor("battery"),
                "StatusIcon_BatteryPercent", CHANNEL_TEMP,
                getString(R.string.status_battery_desc), text, icon,
                NotificationHelper.openApp(this), main);
    }

    private void postAux12v() {
        float value = Telemetry.aux12v(this);
        boolean valid = !Float.isNaN(value);
        String main = valid ? String.format(Locale.US, "%.1f", value) : "?";
        String unit = valid ? "В" : "";
        Icon icon = StatusIconPainter.text(main, unit);
        String text = valid
                ? getString(R.string.status_aux12v_text, main)
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_AUX12V, ICON_AUX12V, rankFor("aux12v"),
                "StatusIcon_Aux12v", CHANNEL_TEMP,
                getString(R.string.status_aux12v_title), text, icon,
                NotificationHelper.openApp(this), main);
    }

    private void postTotal() {
        float odo = Telemetry.odometerKm(this);
        boolean valid = !Float.isNaN(odo);
        String main = valid ? String.valueOf(Math.round(odo)) : "?";
        Icon icon = StatusIconPainter.text(main, "");
        String text = valid
                ? getString(R.string.status_total_text, Math.round(odo))
                : getString(R.string.status_unavailable);
        postStatusIcon(NOTIF_TOTAL, ICON_TOTAL, rankFor("total"),
                "StatusIcon_TotalMileage", CHANNEL_TEMP,
                getString(R.string.status_total_title), text, icon,
                NotificationHelper.openApp(this), main);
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
        Icon icon = StatusIconPainter.text(main, "");
        String text = valid
                ? getString(R.string.status_trip_text, main)
                : getString(R.string.status_unavailable);
        Intent reset = new Intent(this, TripResetService.class);
        PendingIntent pending = PendingIntent.getForegroundService(this, ICON_TRIP, reset,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_TRIP, ICON_TRIP, rankFor("trip"),
                "StatusIcon_TripMileage", CHANNEL_TEMP,
                getString(R.string.status_trip_title), text, icon, pending, main);
    }

    private void postWifi() {
        int level = computeWifiLevel();
        Icon icon = StatusIconPainter.wifi(level);
        String text = level == WIFI_OFF
                ? getString(R.string.status_wifi_off)
                : level == WIFI_SEARCHING
                ? getString(R.string.status_wifi_searching)
                : getString(R.string.status_wifi_on);
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_WIFI,
                new Intent(this, WifiActionReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_WIFI, ICON_WIFI, rankFor("wifi"),
                "StatusIcon_WifiApply", CHANNEL_WIFI,
                getString(R.string.status_wifi_title), text, icon, pending,
                String.valueOf(level));
    }

    private void postCpu() {
        postCpu(false);
    }

    private void postCpu(boolean retry) {
        CpuTelemetry.Reading reading = CpuTelemetry.sample(this);
        Integer load = reading == null ? null : reading.loadPercent;
        Integer temp = reading == null ? null : reading.temperatureCelsius;
        String loadText = load != null ? load + "%" : "--%";
        String tempText = temp != null ? temp + "°C" : "--°C";
        Icon icon = StatusIconPainter.cpu(loadText, tempText,
                load != null && load >= 85, temp != null && temp >= 75);
        String text = getString(R.string.status_cpu_text, loadText, tempText);
        postStatusIcon(NOTIF_CPU, ICON_CPU, rankFor("cpu"),
                "StatusIcon_CpuThermal", CHANNEL_TEMP,
                getString(R.string.status_cpu_title), text, icon,
                NotificationHelper.openApp(this), loadText + " " + tempText);
        // Первый замер нагрузки задаёт только базовые счётчики (нужен второй через >=3 с).
        if (load == null && !retry) {
            handler.postDelayed(() -> {
                if (Prefs.statusCpu(StatusIconService.this)) postCpu(true);
            }, 3500L);
        }
    }

    private void postSplit() {
        boolean active = com.ex2tools.iv.split.SplitScreenController.isSplitActive(this);
        Icon icon = StatusIconPainter.split(active);
        PendingIntent pending = PendingIntent.getForegroundService(this, ICON_SPLIT,
                new Intent(this, com.ex2tools.iv.split.SplitScreenService.class)
                        .setAction(com.ex2tools.iv.split.SplitScreenService.ACTION_SHOW_PANEL),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_SPLIT, ICON_SPLIT, rankFor("split"),
                "StatusIcon_SplitScreen", CHANNEL_TEMP,
                getString(R.string.status_split_title),
                getString(active ? R.string.status_split_active : R.string.status_split_open),
                icon, pending, active ? "1" : "0");
    }

    private void postOverlayToggle() {
        boolean hidden = Prefs.overlayPinnedHidden(this);
        Icon icon = StatusIconPainter.overlay(hidden);
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_OVERLAY_TOGGLE,
                new Intent(this, OverlayToggleReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        postStatusIcon(NOTIF_OVERLAY_TOGGLE, ICON_OVERLAY_TOGGLE, rankFor("overlay"),
                "StatusIcon_OverlayToggle", CHANNEL_TEMP,
                getString(R.string.status_overlay_toggle_title),
                getString(hidden ? R.string.status_overlay_toggle_show
                        : R.string.status_overlay_toggle_hide),
                icon, pending, hidden ? "1" : "0");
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

        Icon icon = StatusIconPainter.brightness(this, brighter);
        PendingIntent pending = PendingIntent.getBroadcast(this, ICON_BRIGHTNESS,
                new Intent(this, BrightnessActionReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        if (postStatusIcon(NOTIF_BRIGHTNESS, ICON_BRIGHTNESS, rankFor("brightness"),
                "StatusIcon_BrightnessApply", CHANNEL_BRIGHTNESS,
                getString(R.string.status_brightness_title),
                getString(R.string.status_brightness_text), icon, pending,
                brighter ? "1" : "0")) {
            lastBrightnessIncrease = brighter;
        }
    }

    private Icon transparentIcon() {
        return StatusIconPainter.transparent();
    }

    private boolean postStatusIcon(int notifId, int iconId, int rank, String describe,
                                String channel, String title, String text,
                                Icon icon, PendingIntent pending, String extra) {
        if (callActive && !postHidden) return false;
        String signature = iconId + "|" + rank + "|" + describe + "|" + postHidden
                + "|" + title + "|" + text + "|" + (extra == null ? "" : extra);
        if (!forceRepost && signature.equals(lastSig.get(notifId))) return true;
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
            bundle.putInt("flag_status_icon_specific_width", wideIcon(notifId));
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            LogStore.add(this, "status " + describe + " notif=" + notifId
                    + " icon=" + iconId + " rank=" + rank + " text=" + text
                    + (postHidden ? " hide" : ""));
            if (batchingStatus) {
                pendingStatus.add(new PendingStatus(notifId, notification));
                lastSig.put(notifId, signature);
                return true;
            }
            if (nm == null) return false;
            nm.notify(notifId, notification);
            lastSig.put(notifId, signature);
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
        float cold = widthFor(paint, base, small, gap, "-40.0", "°C");
        float hot = widthFor(paint, base, small, gap, "100.0", "%");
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

    private int wideIcon(int notifId) {
        return notifId == NOTIF_CPU ? dp(CPU_WIDTH_DP) : 0;
    }

    private void cancel(int id) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(id);
        } catch (Throwable ignored) {
        }
        lastRank.remove(id);
        lastSig.remove(id);
    }

    private void cancelAll() {
        cancel(NOTIF_TEMP);
        cancel(NOTIF_BATTERY);
        cancel(NOTIF_TOTAL);
        cancel(NOTIF_TRIP);
        cancel(NOTIF_WIFI);
        cancel(NOTIF_BRIGHTNESS);
        cancel(NOTIF_AUX12V);
        cancel(LEGACY_NOTIF_DATE);
        cancel(NOTIF_USB_HIDE);
        cancel(NOTIF_OVERLAY_TOGGLE);
        cancel(NOTIF_SPLIT);
    }

    private void clearOldNotifications() {
        for (int id : new int[]{LEGACY_NOTIF_THEME, LEGACY_NOTIF_DATE, 18020, 18024, 18026, 18028, 18021}) cancel(id);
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
