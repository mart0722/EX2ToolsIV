package com.ex2tools.iv.scenarios;

import android.app.NotificationManager;
import android.app.ActivityManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbManager;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.widgets.WidgetsCommon;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Движок сценариев: триггеры, условия и действия. */
public final class ScenarioService extends Service {

    private static final String TAG = "EX2Scenarios";
    private static final String ACTION_BOOT = "com.ex2tools.iv.scenario.BOOT";
    private static final String ACTION_MANUAL = "com.ex2tools.iv.scenario.MANUAL";
    public static final String ACTION_VOICE_TEXT = "com.ex2tools.iv.scenario.VOICE_TEXT";
    public static final String EXTRA_VOICE_TEXT = "voice_text";
    public static final String ACTION_STEERING_KEY = "com.ex2tools.iv.scenario.STEERING_KEY";
    public static final String EXTRA_STEERING_KEY = "steering_key";
    public static final String ACTION_WAKE = "com.ex2tools.iv.scenario.WAKE";
    public static final String EXTRA_FORCE = "scenario_force";
    private static final String EXTRA_ID = "scenario_id";
    private static final long APP_POLL_MS = 2000L;
    private static final long TIME_TICK_MS = 30_000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private static final Set<String> RUNNING = ConcurrentHashMap.newKeySet();
    private static final Set<String> CANCELLED = ConcurrentHashMap.newKeySet();
    private static final java.util.Map<String, ScenarioContext> ACTIVE = new ConcurrentHashMap<>();
    private static volatile boolean SERVICE_RUNNING;
    private final java.util.Map<String, Boolean> thresholdState = new ConcurrentHashMap<>();
    private final java.util.Map<String, Boolean> doorState = new ConcurrentHashMap<>();
    private final java.util.Map<String, Boolean> appRunState = new ConcurrentHashMap<>();
    private final Object lock = new Object();

    private final List<Scenario> scenarios = new ArrayList<>();
    private final VehicleState.Listener vehicleListener = this::onVehicleStateChanged;
    private boolean receiverRegistered;
    private boolean appPolling;
    private Boolean lastIgnition;
    private String lastGear;
    private String lastForeground;
    private long lastTimeMinute = -1L;
    private int lastDay = -1;
    private long lastWakeAt;

    private final Runnable timeTick = new Runnable() {
        @Override
        public void run() {
            long minute = System.currentTimeMillis() / 60_000L;
            if (minute != lastTimeMinute) {
                lastTimeMinute = minute;
                fire(ScenarioTypes.T_TIME);
            }
            int day = ScenarioEngine.todayCode();
            if (lastDay > 0 && day != lastDay) {
                lastDay = day;
                JSONObject event = new JSONObject();
                try {
                    event.put("day", String.valueOf(day));
                } catch (Throwable ignored) {
                }
                fire(ScenarioTypes.T_WEEKDAY, event);
            } else if (lastDay < 0) {
                lastDay = day;
            }
            handler.postDelayed(this, TIME_TICK_MS);
        }
    };

    private final Runnable appTick = new Runnable() {
        @Override
        public void run() {
            if (!appPolling) return;
            String foreground = ScenarioForeground.foregroundPackage(ScenarioService.this);
            if (foreground != null && !foreground.equals(lastForeground)) {
                String previous = lastForeground;
                lastForeground = foreground;
                if (previous != null && !previous.isEmpty()) {
                    JSONObject closeEvent = new JSONObject();
                    try {
                        closeEvent.put("package", previous);
                    } catch (Throwable ignored) {
                    }
                    fire(ScenarioTypes.T_APP_CLOSE, closeEvent);
                }
                JSONObject event = new JSONObject();
                try {
                    event.put("package", foreground);
                } catch (Throwable ignored) {
                }
                fire(ScenarioTypes.T_APP_OPEN, event);
            }
            fireAppRunTriggers();
            handler.postDelayed(this, APP_POLL_MS);
        }
    };

    private final BroadcastReceiver receiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            Log.i(TAG, "broadcast " + action);
            switch (action) {
                case Intent.ACTION_SCREEN_ON -> {
                    fire(ScenarioTypes.T_SCREEN_ON);
                    fireWake();
                }
                case Intent.ACTION_SCREEN_OFF -> fire(ScenarioTypes.T_SCREEN_OFF);
                case Intent.ACTION_USER_PRESENT -> {
                    fire(ScenarioTypes.T_UNLOCK);
                    fireWake();
                }
                case ACTION_VOICE_TEXT -> {
                    String text = intent.getStringExtra(EXTRA_VOICE_TEXT);
                    if (text != null && !text.trim().isEmpty()) {
                        JSONObject event = new JSONObject();
                        try {
                            event.put("text", text);
                        } catch (Throwable ignored) {
                        }
                        fire(ScenarioTypes.T_VOICE, event);
                    }
                }
                case ACTION_STEERING_KEY -> {
                    int key = intent.getIntExtra(EXTRA_STEERING_KEY, -1);
                    if (key > 0) {
                        JSONObject event = new JSONObject();
                        try {
                            event.put("code", String.valueOf(key));
                        } catch (Throwable ignored) {
                        }
                        fire(ScenarioTypes.T_STEERING, event);
                    }
                }
                case Intent.ACTION_POWER_CONNECTED -> fire(ScenarioTypes.T_CHARGING_ON);
                case Intent.ACTION_POWER_DISCONNECTED -> fire(ScenarioTypes.T_CHARGING_OFF);
                case UsbManager.ACTION_USB_DEVICE_ATTACHED -> fire(ScenarioTypes.T_USB_ON);
                case UsbManager.ACTION_USB_DEVICE_DETACHED -> fire(ScenarioTypes.T_USB_OFF);
                case TelephonyManager.ACTION_PHONE_STATE_CHANGED -> {
                    String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
                    if (TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
                        fire(ScenarioTypes.T_CALL_RINGING);
                    } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(state)) {
                        fire(ScenarioTypes.T_CALL_OFFHOOK);
                    } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(state)) {
                        fire(ScenarioTypes.T_CALL_IDLE);
                    }
                }
                case WifiManager.NETWORK_STATE_CHANGED_ACTION -> {
                    NetworkInfo info = intent.getParcelableExtra(WifiManager.EXTRA_NETWORK_INFO);
                    if (info == null || info.getType() != ConnectivityManager.TYPE_WIFI) return;
                    if (info.isConnected()) {
                        fire(ScenarioTypes.T_WIFI_ON);
                        String ssid = ScenarioEngine.currentSsid(ScenarioService.this);
                        if (!ssid.isEmpty()) {
                            JSONObject event = new JSONObject();
                            try {
                                event.put("ssid", ssid);
                            } catch (Throwable ignored) {
                            }
                            fire(ScenarioTypes.T_WIFI_SSID, event);
                        }
                    } else if (info.getState() == NetworkInfo.State.DISCONNECTED) {
                        fire(ScenarioTypes.T_WIFI_OFF);
                    }
                }
                default -> {
                }
            }
        }
    };

    public static void sync(Context c) {
        try {
            com.ex2tools.iv.voice.SteeringKeysService.sync(c);
        } catch (Throwable ignored) {
        }
        List<Scenario> list = ScenarioStore.load(c);
        boolean enabled = false;
        for (Scenario scenario : list) {
            if (scenario.enabled) {
                enabled = true;
                break;
            }
        }
        if (enabled && !ServiceModeManager.isActive(c)) {
            start(c);
        } else {
            stop(c);
        }
    }

    public static boolean isRunning(String id) {
        return id != null && !id.isEmpty() && RUNNING.contains(id);
    }

    public static boolean isCancelled(String id) {
        return id != null && !id.isEmpty() && CANCELLED.contains(id);
    }

    public static void registerActive(String id, ScenarioContext ctx) {
        if (id != null && ctx != null) ACTIVE.put(id, ctx);
    }

    public static void unregisterActive(String id) {
        if (id != null) ACTIVE.remove(id);
    }

    public static void cancel(Context c, String id) {
        if (id == null || id.isEmpty()) return;
        CANCELLED.add(id);
        ScenarioContext ctx = ACTIVE.get(id);
        if (ctx != null) ctx.cancel();
        LogStore.add(c, "scenario " + id + ": cancel requested");
    }

    public static boolean hasSteeringTrigger(Context c) {
        for (Scenario scenario : ScenarioStore.load(c)) {
            if (!scenario.enabled) continue;
            for (ScenarioRule trigger : scenario.triggers) {
                if (ScenarioTypes.T_STEERING.equals(trigger.type)) return true;
            }
        }
        return false;
    }

    public static void start(Context c) {
        try {
            ContextCompat.startForegroundService(c, new Intent(c, ScenarioService.class));
        } catch (Throwable t) {
            LogStore.add(c, "scenario service start failed: " + t);
        }
    }

    public static void startBoot(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, ScenarioService.class).setAction(ACTION_BOOT));
        } catch (Throwable t) {
            LogStore.add(c, "scenario service boot start failed: " + t);
        }
    }

    public static void startWake(Context c) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, ScenarioService.class).setAction(ACTION_WAKE));
        } catch (Throwable t) {
            LogStore.add(c, "scenario service wake start failed: " + t);
        }
    }

    public static void runManual(Context c, String id) {
        runManual(c, id, false);
    }

    public static void runManual(Context c, String id, boolean force) {
        try {
            ContextCompat.startForegroundService(c,
                    new Intent(c, ScenarioService.class)
                            .setAction(ACTION_MANUAL)
                            .putExtra(EXTRA_ID, id)
                            .putExtra(EXTRA_FORCE, force));
        } catch (Throwable t) {
            LogStore.add(c, "scenario manual start failed: " + t);
        }
    }

    public static boolean isServiceRunning() {
        return SERVICE_RUNNING;
    }

    public static boolean hasWakeTrigger(Context c) {
        for (Scenario scenario : ScenarioStore.load(c)) {
            if (!scenario.enabled) continue;
            for (ScenarioRule trigger : scenario.triggers) {
                if (ScenarioTypes.T_WAKE.equals(trigger.type)) return true;
            }
        }
        return false;
    }

    public static void stop(Context c) {
        try {
            c.stopService(new Intent(c, ScenarioService.class));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "onCreate");
        SERVICE_RUNNING = true;
        startForeground(NotificationHelper.ID_SCENARIOS,
                NotificationHelper.scenarios(this, ""));
        reload();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        filter.addAction(ACTION_VOICE_TEXT);
        filter.addAction(ACTION_STEERING_KEY);
        filter.addAction(Intent.ACTION_POWER_CONNECTED);
        filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(TelephonyManager.ACTION_PHONE_STATE_CHANGED);
        filter.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        try {
            // System broadcasts (SCREEN_ON, USER_PRESENT, Wi-Fi) are sent by the
            // platform; NOT_EXPORTED blocks them with a permission denial on Android 13+.
            ContextCompat.registerReceiver(this, receiver, filter,
                    ContextCompat.RECEIVER_EXPORTED);
            receiverRegistered = true;
        } catch (RuntimeException e) {
            LogStore.add(this, "scenario receiver failed: " + e);
        }
        VehicleState.get().addListener(vehicleListener);
        lastIgnition = Telemetry.ignitionOn();
        lastGear = gearName(Telemetry.gear(this));
        lastForeground = ScenarioForeground.foregroundPackage(this);
        lastDay = ScenarioEngine.todayCode();
        handler.post(timeTick);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        boolean force = intent != null
                && ACTION_MANUAL.equals(action)
                && intent.getBooleanExtra(EXTRA_FORCE, false);
        Log.i(TAG, "onStartCommand action=" + action + " force=" + force);
        if (!enabled(this)) {
            Log.i(TAG, "stop: service mode");
            stopSelf();
            return START_NOT_STICKY;
        }
        reload();
        if (!force && !hasEnabled()) {
            Log.i(TAG, "stop: no enabled scenarios");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_BOOT.equals(action)) {
            fire(ScenarioTypes.T_BOOT);
        } else if (ACTION_WAKE.equals(action)) {
            fireWake();
        } else if (ACTION_MANUAL.equals(action) && intent != null) {
            fireManual(intent.getStringExtra(EXTRA_ID), force);
        }
        return START_STICKY;
    }

    private void reload() {
        List<Scenario> loaded = ScenarioStore.load(this);
        synchronized (lock) {
            scenarios.clear();
            scenarios.addAll(loaded);
        }
        thresholdState.clear();
        doorState.clear();
        appRunState.clear();
        updateNotification();
        updateAppPoll();
    }

    private void updateNotification() {
        int count = 0;
        synchronized (lock) {
            for (Scenario scenario : scenarios) if (scenario.enabled) count++;
        }
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NotificationHelper.ID_SCENARIOS,
                        NotificationHelper.scenarios(this, String.valueOf(count)));
            }
        } catch (Throwable ignored) {
        }
    }

    private void updateAppPoll() {
        boolean needed = false;
        synchronized (lock) {
            for (Scenario scenario : scenarios) {
                if (!scenario.enabled) continue;
                for (ScenarioRule trigger : scenario.triggers) {
                    if (ScenarioTypes.T_APP_OPEN.equals(trigger.type)
                            || ScenarioTypes.T_APP_CLOSE.equals(trigger.type)
                            || ScenarioTypes.T_APP_RUN.equals(trigger.type)) {
                        needed = true;
                        break;
                    }
                }
                if (needed) break;
            }
        }
        if (needed && !appPolling) {
            appPolling = true;
            handler.post(appTick);
        } else if (!needed) {
            appPolling = false;
            handler.removeCallbacks(appTick);
        }
    }

    private boolean hasEnabled() {
        synchronized (lock) {
            for (Scenario scenario : scenarios) if (scenario.enabled) return true;
        }
        return false;
    }

    private boolean enabled(Context c) {
        return !ServiceModeManager.isActive(c);
    }

    private void onVehicleStateChanged() {
        Boolean ignition = Telemetry.ignitionOn();
        if (ignition != null && !ignition.equals(lastIgnition)) {
            lastIgnition = ignition;
            fire(ignition ? ScenarioTypes.T_IGNITION_ON : ScenarioTypes.T_IGNITION_OFF);
        } else if (lastIgnition == null) {
            lastIgnition = ignition;
        }
        int gearValue = Telemetry.gear(this);
        String gear = gearName(gearValue);
        if (gear != null && !gear.equals(lastGear)) {
            lastGear = gear;
            JSONObject event = new JSONObject();
            try {
                event.put("gear", gear);
            } catch (Throwable ignored) {
            }
            fire(ScenarioTypes.T_GEAR, event);
        }
        fireThreshold(ScenarioTypes.T_SPEED,
                String.valueOf(Math.round(WidgetsCommon.readSpeed(this))));
        Integer soc = WidgetsCommon.readSoc();
        if (soc != null) fireThreshold(ScenarioTypes.T_SOC, String.valueOf(soc));
        float range = WidgetsCommon.readRangeKm();
        if (!Float.isNaN(range) && !Float.isInfinite(range)) {
            fireThreshold(ScenarioTypes.T_RANGE, String.valueOf(range));
        }
        fireDoorTriggers();
    }

    private void fireDoorTriggers() {
        List<Scenario> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(scenarios);
        }
        for (Scenario scenario : snapshot) {
            if (!scenario.enabled) continue;
            for (int i = 0; i < scenario.triggers.size(); i++) {
                ScenarioRule trigger = scenario.triggers.get(i);
                if (trigger == null || !ScenarioTypes.T_DOOR.equals(trigger.type)) continue;
                boolean open = ScenarioEngine.doorOpen(this, trigger.string("door", "driver"));
                boolean desired = trigger.bool("open", true);
                boolean satisfied = open == desired;
                String key = scenario.id + "#door#" + i;
                Boolean was = doorState.put(key, satisfied);
                if (satisfied && (was == null || !was)) {
                    submit(scenario, ScenarioTypes.T_DOOR);
                }
            }
        }
    }

    private void fireAppRunTriggers() {
        List<Scenario> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(scenarios);
        }
        boolean needed = false;
        for (Scenario scenario : snapshot) {
            if (!scenario.enabled) continue;
            for (ScenarioRule trigger : scenario.triggers) {
                if (ScenarioTypes.T_APP_RUN.equals(trigger.type)) {
                    needed = true;
                    break;
                }
            }
            if (needed) break;
        }
        if (!needed) return;
        java.util.Set<String> packages = runningPackages();
        for (Scenario scenario : snapshot) {
            if (!scenario.enabled) continue;
            for (int i = 0; i < scenario.triggers.size(); i++) {
                ScenarioRule trigger = scenario.triggers.get(i);
                if (trigger == null || !ScenarioTypes.T_APP_RUN.equals(trigger.type)) continue;
                String pkg = trigger.string("package", "");
                if (pkg.isEmpty()) continue;
                boolean now = packages.contains(pkg);
                String key = scenario.id + "#run#" + i;
                Boolean was = appRunState.put(key, now);
                if (now && (was == null || !was)) {
                    submit(scenario, ScenarioTypes.T_APP_RUN);
                }
            }
        }
    }

    private java.util.Set<String> runningPackages() {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
            if (am == null) return out;
            List<ActivityManager.RunningAppProcessInfo> processes = am.getRunningAppProcesses();
            if (processes == null) return out;
            for (ActivityManager.RunningAppProcessInfo process : processes) {
                if (process == null) continue;
                if (process.pkgList != null) {
                    for (String pkg : process.pkgList) {
                        if (pkg != null) out.add(pkg);
                    }
                }
                if (process.processName != null) out.add(process.processName);
            }
        } catch (Throwable t) {
            LogStore.add(this, "scenario running processes failed: " + t);
        }
        return out;
    }

    private void fireThreshold(String type, String value) {
        Double current = ScenarioValue.number(value);
        if (current == null) return;
        List<Scenario> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(scenarios);
        }
        for (Scenario scenario : snapshot) {
            if (!scenario.enabled) continue;
            for (int i = 0; i < scenario.triggers.size(); i++) {
                ScenarioRule trigger = scenario.triggers.get(i);
                if (trigger == null || !type.equals(trigger.type)) continue;
                Double threshold = ScenarioValue.number(trigger.string("value", "0"));
                if (threshold == null) continue;
                boolean satisfied = switch (trigger.string("op", ">")) {
                    case "<" -> current < threshold;
                    case ">=" -> current >= threshold;
                    case "<=" -> current <= threshold;
                    case "=", "==" -> Math.abs(current - threshold) < 0.0001;
                    case "!=" -> Math.abs(current - threshold) >= 0.0001;
                    default -> current > threshold;
                };
                String key = scenario.id + "#" + type + "#" + i;
                Boolean was = thresholdState.put(key, satisfied);
                if (satisfied && (was == null || !was)) {
                    submit(scenario, type);
                }
            }
        }
    }

    private static String gearName(int value) {
        if (value == CarProps.GEAR_PARK) return "P";
        if (value == CarProps.GEAR_DRIVE) return "D";
        return null;
    }

    private void fireWake() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastWakeAt < 3000L) return;
        lastWakeAt = now;
        fire(ScenarioTypes.T_WAKE);
    }

    private void fire(String type) {
        fire(type, new JSONObject());
    }

    private void fire(String type, JSONObject event) {
        if (!enabled(this)) return;
        List<Scenario> snapshot;
        synchronized (lock) {
            snapshot = new ArrayList<>(scenarios);
        }
        for (Scenario scenario : snapshot) {
            if (!scenario.enabled) continue;
            for (ScenarioRule trigger : scenario.triggers) {
                if (ScenarioEngine.matchesTrigger(this, trigger, type, event)) {
                    submit(scenario, type);
                    break;
                }
            }
        }
    }

    private void fireManual(String id, boolean force) {
        if (id == null || id.isEmpty()) return;
        Scenario target = null;
        synchronized (lock) {
            for (Scenario scenario : scenarios) {
                if (id.equals(scenario.id)) {
                    target = scenario;
                    break;
                }
            }
        }
        if (target != null) submit(target, ScenarioTypes.T_MANUAL, force);
    }

    private void submit(Scenario scenario, String trigger) {
        submit(scenario, trigger, false);
    }

    private void submit(Scenario scenario, String trigger, boolean force) {
        if (!RUNNING.add(scenario.id)) {
            LogStore.add(this, "scenario " + scenario.name + ": already running");
            return;
        }
        CANCELLED.remove(scenario.id);
        executor.execute(() -> {
            try {
                ScenarioEngine.run(this, scenario, trigger, new JSONObject(), force);
            } catch (Throwable t) {
                LogStore.add(this, "scenario " + scenario.name + " failed: " + t);
            } finally {
                RUNNING.remove(scenario.id);
            }
        });
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "onDestroy");
        SERVICE_RUNNING = false;
        handler.removeCallbacksAndMessages(null);
        VehicleState.get().removeListener(vehicleListener);
        if (receiverRegistered) {
            try {
                unregisterReceiver(receiver);
            } catch (Throwable ignored) {
            }
        }
        executor.shutdownNow();
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NotificationHelper.ID_SCENARIOS);
        } catch (Throwable ignored) {
        }
        stopForeground(true);
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
