package com.ex2tools.iv.sensor;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.PowerManager;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Фоновое сканирование BLE и разбор MiBeacon от внешнего датчика (Xiaomi).
 *
 * Работает без BouncyCastle: AES-CCM разбирает {@link AesCcm}.
 * Сканирование идёт постоянно, пока сервис климата запущен: датчик рекламируется
 * примерно раз в минуту, поэтому окна сканирования низкого энергопотребления
 * могут пропускать пакеты. При долгом молчании сканер перезапускается.
 */
public final class CabinSensor {

    public static final ParcelUuid MIBEACON =
            ParcelUuid.fromString("0000fe95-0000-1000-8000-00805f9b34fb");
    /** BTHome v2 (pvvx firmware): реклама каждые 2.5 с, без шифрования. */
    public static final ParcelUuid BTHOME =
            ParcelUuid.fromString("0000fcd2-0000-1000-8000-00805f9b34fb");

    private static final long WATCHDOG_MS = 60_000L;
    private static final long RESTART_AFTER_MS = 5 * 60_000L;
    /** Короткий низколатентный скан после пробуждения/старта: первый пакет за 1–5 с. */
    private static final long FAST_SCAN_MS = 20_000L;
    private static final int SCREEN_ON_RETRIES = 4;

    public interface Listener {
        void onReading(MiBeacon.Reading reading);
    }

    /** Устройство, замеченное при сканировании: для выбора датчика в настройках. */
    public static final class Seen {
        public final String address;
        public String name;
        public int rssi;
        public long at;
        public boolean decoded;
        public float tempC = Float.NaN;
        public String format = "";

        Seen(String address) {
            this.address = address;
        }
    }

    private static volatile CabinSensor instance;

    private final Context app;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ex2-cabin-sensor");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, Seen> seen = new ConcurrentHashMap<>();

    private static final long UI_SCAN_MS = 20_000L;

    private BluetoothLeScanner scanner;
    private volatile boolean scanning;
    private volatile boolean wanted;
    private volatile boolean uiScan;
    private boolean receiverRegistered;
    private volatile long lastPacketAt;
    private volatile long lastScanRestartAt;
    private volatile long fastUntil;
    private volatile String status = "выключен";
    private volatile MiBeacon.Reading last;
    private int screenOnRetries;
    private final Runnable uiScanTimeout = new Runnable() {
        @Override
        public void run() {
            if (!uiScan) return;
            uiScan = false;
            if (wanted) {
                LogStore.add(app, "cabin sensor: ui scan timeout, back to background");
                applyScanMode();
            } else {
                stopScanOnly();
            }
        }
    };
    private final Runnable fastScanTimeout = new Runnable() {
        @Override
        public void run() {
            if (!wanted || uiScan) return;
            if (System.currentTimeMillis() >= fastUntil) {
                LogStore.add(app, "cabin sensor: fast scan done, back to low power");
                applyScanMode();
            }
        }
    };
    private final Runnable screenOnRetry = new Runnable() {
        @Override
        public void run() {
            if (!wanted || uiScan) return;
            if (scanning) {
                screenOnRetries = 0;
                return;
            }
            if (screenInteractive()) {
                applyScanMode();
            }
            if (!scanning && screenOnRetries > 0) {
                screenOnRetries--;
                handler.postDelayed(this, 1500L);
            }
        }
    };

    private final BroadcastReceiver btReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) return;
            String action = intent.getAction();
            if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
                int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1);
                if (state == BluetoothAdapter.STATE_ON) {
                    if (wanted && !uiScan) {
                        // BT поднялся после сна/загрузки — сразу ловим датчик
                        // низколатентным сканом, не дожидаясь watchdog.
                        resumeFromWake("bluetooth on");
                    }
                } else if (state == BluetoothAdapter.STATE_OFF) {
                    stopScanOnly();
                    setStatus("Bluetooth выключен");
                }
            } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                // В выключенном экране (машина закрыта/спит) BLE-скан не держим:
                // постоянное сканирование держит wakelock BT-стека и мешает ГУ уснуть.
                if (uiScan) return;
                handler.removeCallbacks(screenOnRetry);
                handler.removeCallbacks(fastScanTimeout);
                screenOnRetries = 0;
                fastUntil = 0L;
                stopScanOnly();
                if (wanted) status = "пауза (экран выключен)";
                LogStore.add(app, "cabin sensor: screen off, scan paused");
            } else if (Intent.ACTION_SCREEN_ON.equals(action)) {
                if (wanted && !uiScan) {
                    resumeFromWake("screen on");
                }
            }
        }
    };

    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!wanted) return;
            long now = System.currentTimeMillis();
            String mac = Prefs.sensorMac(app);
            if (!uiScan && screenInteractive() && !mac.isEmpty()) {
                if (!scanning) {
                    // Страховка на случай гонки с BT/экраном: скан должен идти,
                    // пока экран активен (раньше start() при wanted=true молчал).
                    LogStore.add(app, "cabin sensor: watchdog resume scan");
                    resumeFromWake("watchdog");
                } else if (bluetoothReady()
                        && (lastPacketAt == 0 || now - lastPacketAt > RESTART_AFTER_MS)
                        && now - lastScanRestartAt > WATCHDOG_MS) {
                    LogStore.add(app, "cabin sensor: no packets for "
                            + (lastPacketAt == 0 ? "?" : ((now - lastPacketAt) / 1000) + "s")
                            + ", restart scan");
                    restart();
                }
            }
            handler.postDelayed(this, WATCHDOG_MS);
        }
    };

    private boolean screenInteractive() {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Throwable t) {
            return true;
        }
    }

    public static CabinSensor get(Context context) {
        CabinSensor local = instance;
        if (local == null) {
            synchronized (CabinSensor.class) {
                local = instance;
                if (local == null) {
                    local = new CabinSensor(context.getApplicationContext());
                    instance = local;
                }
            }
        }
        return local;
    }

    private CabinSensor(Context app) {
        this.app = app;
    }

    public static boolean hasLocationPermission(Context c) {
        try {
            return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Фоновое сканирование: после старта/пробуждения короткий низколатентный
     * бурст, затем низкая частота с фильтром по MAC.
     */
    public boolean start() {
        boolean wasWanted = wanted;
        wanted = true;
        registerReceiverIfNeeded();
        if (!wasWanted) {
            handler.removeCallbacks(watchdog);
            handler.postDelayed(watchdog, WATCHDOG_MS);
            LogStore.add(app, "cabin sensor: scan requested");
            beginFastScan("start");
            applyScanMode();
        } else if (!scanning && screenInteractive()) {
            resumeFromWake("resume");
        }
        return scanning;
    }

    /** Пробуждение ГУ (ACTION_BOOT_HU / экран включён): сразу быстрый поиск датчика. */
    public void onWake(String reason) {
        if (!wanted || uiScan) return;
        resumeFromWake(reason);
    }

    private void resumeFromWake(String reason) {
        beginFastScan(reason);
        screenOnRetries = SCREEN_ON_RETRIES;
        handler.removeCallbacks(screenOnRetry);
        if (screenInteractive()) {
            applyScanMode();
        }
        if (!scanning) {
            handler.postDelayed(screenOnRetry, 1000L);
        }
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, WATCHDOG_MS);
    }

    private void beginFastScan(String reason) {
        long now = System.currentTimeMillis();
        fastUntil = Math.max(fastUntil, now + FAST_SCAN_MS);
        handler.removeCallbacks(fastScanTimeout);
        handler.postDelayed(fastScanTimeout, FAST_SCAN_MS);
        LogStore.add(app, "cabin sensor: fast scan " + (FAST_SCAN_MS / 1000L)
                + "s (" + reason + ")");
    }

    private void setStatus(String next) {
        if (next == null) next = "";
        if (!next.equals(status)) {
            status = next;
            LogStore.add(app, "cabin sensor: " + next);
        }
    }

    private boolean bluetoothReady() {
        try {
            BluetoothManager manager =
                    (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            return adapter != null && adapter.isEnabled() && hasLocationPermission(app);
        } catch (Throwable t) {
            return false;
        }
    }

    /** Короткий активный поиск датчиков для окна «Найти датчик» (LOW_LATENCY, 20 с). */
    public void startUiScan() {
        wanted = true;
        uiScan = true;
        registerReceiverIfNeeded();
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, WATCHDOG_MS);
        handler.removeCallbacks(uiScanTimeout);
        handler.postDelayed(uiScanTimeout, UI_SCAN_MS);
        applyScanMode();
    }

    /** Завершить активный поиск и вернуться к фоновому сканированию. */
    public void stopUiScan() {
        handler.removeCallbacks(uiScanTimeout);
        if (!uiScan) return;
        uiScan = false;
        if (wanted) applyScanMode();
        else stopScanOnly();
    }

    public void stop() {
        wanted = false;
        uiScan = false;
        handler.removeCallbacks(watchdog);
        handler.removeCallbacks(uiScanTimeout);
        handler.removeCallbacks(fastScanTimeout);
        handler.removeCallbacks(screenOnRetry);
        fastUntil = 0L;
        screenOnRetries = 0;
        if (receiverRegistered) {
            try {
                app.unregisterReceiver(btReceiver);
            } catch (Throwable ignored) {
            }
            receiverRegistered = false;
        }
        stopScanOnly();
        status = "выключен";
        LogStore.add(app, "cabin sensor: scan stopped");
    }

    public void restart() {
        if (!wanted) return;
        lastScanRestartAt = System.currentTimeMillis();
        stopScanOnly();
        beginFastScan("restart");
        boolean ok = applyScanMode();
        if (!ok) LogStore.add(app, "cabin sensor: restart failed (" + status + ")");
        handler.removeCallbacks(watchdog);
        handler.postDelayed(watchdog, WATCHDOG_MS);
    }

    private void registerReceiverIfNeeded() {
        if (receiverRegistered) return;
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            app.registerReceiver(btReceiver, filter);
            receiverRegistered = true;
        } catch (Throwable ignored) {
        }
    }

    private boolean applyScanMode() {
        if (!wanted) {
            stopScanOnly();
            return false;
        }
        if (uiScan) {
            stopScanOnly();
            return startScan(true, true);
        }
        if (!screenInteractive()) {
            // Экран выключен (машина закрыта): не сканируем, чтобы не держать
            // wakelock Bluetooth-стека и дать ГУ уйти в сон.
            stopScanOnly();
            status = "пауза (экран выключен)";
            return false;
        }
        stopScanOnly();
        return startScan(false, System.currentTimeMillis() < fastUntil);
    }

    private boolean startScan(boolean ui, boolean fast) {
        BluetoothManager manager =
                (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
        if (adapter == null) {
            setStatus("Bluetooth недоступен");
            return false;
        }
        if (!adapter.isEnabled()) {
            setStatus("Bluetooth выключен");
            return false;
        }
        if (!hasLocationPermission(app)) {
            setStatus("нет разрешения на геолокацию");
            return false;
        }
        if (scanning) return true;
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            setStatus("BLE-сканер недоступен");
            return false;
        }
        boolean lowLatency = ui || fast;
        ScanSettings settings = new ScanSettings.Builder()
                .setScanMode(lowLatency ? ScanSettings.SCAN_MODE_LOW_LATENCY
                        : ScanSettings.SCAN_MODE_LOW_POWER)
                .build();
        List<ScanFilter> filters = null;
        String mac = Prefs.sensorMac(app);
        // В быстром бурсте после сна/старта не используем аппаратный фильтр:
        // так датчик ловится сразу, даже если контроллер BLE не применил фильтр.
        if (!ui && !fast && !mac.isEmpty()) {
            try {
                filters = Collections.singletonList(
                        new ScanFilter.Builder().setDeviceAddress(mac).build());
            } catch (Throwable t) {
                filters = null;
            }
        }
        try {
            scanner.startScan(filters, settings, callback);
        } catch (Throwable t) {
            setStatus("не удалось запустить скан");
            LogStore.add(app, "cabin sensor start failed: " + t);
            return false;
        }
        scanning = true;
        status = ui ? "поиск датчика" : "сканирование";
        String mode = ui ? "ui scan (low latency)"
                : (lowLatency ? "fast scan (low latency, no filter)"
                        : "background scan (low power"
                        + (filters != null ? ", filter " + mac : "") + ")");
        LogStore.add(app, "cabin sensor: " + mode);
        return true;
    }

    private void stopScanOnly() {
        if (scanner != null && scanning) {
            try {
                scanner.stopScan(callback);
            } catch (Throwable ignored) {
            }
        }
        scanning = false;
    }

    public boolean isScanning() {
        return scanning;
    }

    public String status() {
        return status;
    }

    public MiBeacon.Reading last() {
        return last;
    }

    public long ageMs() {
        MiBeacon.Reading r = last;
        if (r == null) {
            r = fromPrefs();
        }
        return r == null ? Long.MAX_VALUE : System.currentTimeMillis() - r.at;
    }

    public void addListener(Listener listener) {
        if (listener != null && !listeners.contains(listener)) listeners.add(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    public void clearSeen() {
        seen.clear();
    }

    public List<Seen> seenSnapshot() {
        return new ArrayList<>(seen.values());
    }

    private MiBeacon.Reading fromPrefs() {
        long at = Prefs.sensorAt(app);
        if (at <= 0) return null;
        MiBeacon.Reading r = new MiBeacon.Reading();
        r.tempC = Prefs.sensorTemp(app);
        r.humidity = Prefs.sensorHumidity(app);
        r.battery = Prefs.sensorBattery(app);
        r.at = at;
        return r;
    }

    private final ScanCallback callback = new ScanCallback() {
        @Override
        public void onScanResult(int callbackType, ScanResult result) {
            try {
                handleResult(result);
            } catch (Throwable t) {
                LogStore.add(app, "cabin sensor parse failed: " + t);
            }
        }

        @Override
        public void onScanFailed(int errorCode) {
            scanning = false;
            setStatus("ошибка сканирования " + errorCode);
        }
    };

    private void handleResult(ScanResult result) {
        if (result == null || result.getScanRecord() == null) return;
        Map<ParcelUuid, byte[]> serviceData = result.getScanRecord().getServiceData();
        if (serviceData == null) return;
        byte[] bthome = serviceData.get(BTHOME);
        byte[] mibeacon = serviceData.get(MIBEACON);
        if (bthome == null && mibeacon == null) return;

        String address = result.getDevice() == null ? "" : result.getDevice().getAddress();
        if (address == null) address = "";
        String name = result.getDevice() == null ? "" : result.getDevice().getName();

        Seen entry = seen.get(address);
        if (entry == null) {
            entry = new Seen(address);
            seen.put(address, entry);
        }
        entry.name = name;
        entry.rssi = result.getRssi();
        entry.at = System.currentTimeMillis();
        entry.format = bthome != null ? "BTHome v2" : "MiBeacon";

        String mac = Prefs.sensorMac(app);
        boolean selected = !mac.isEmpty() && mac.equalsIgnoreCase(address);
        MiBeacon.Reading reading;
        if (bthome != null) {
            reading = BTHome.parse(bthome);
            if (reading != null && reading.hasData()) {
                entry.decoded = true;
                entry.tempC = reading.tempC;
            }
            if (reading == null || !reading.hasData()) {
                if (selected && reading != null && reading.error != null) {
                    LogStore.add(app, "cabin sensor: BTHome frame error " + reading.error);
                }
                return;
            }
        } else {
            if (!selected) return;
            String keyHex = Prefs.sensorKey(app);
            if (keyHex.replaceAll("[^0-9A-Fa-f]", "").length() != 32) {
                status = "нужен ключ датчика";
                return;
            }
            byte[] key = MiBeacon.hex(keyHex);
            reading = MiBeacon.parse(mibeacon, MiBeacon.hex(mac.replace(":", "")), key);
            entry.decoded = reading != null && reading.hasData();
            if (entry.decoded) entry.tempC = reading.tempC;
            if (reading == null || !reading.hasData()) {
                if (reading != null && reading.error != null) {
                    LogStore.add(app, "cabin sensor: frame error " + reading.error);
                }
                return;
            }
        }
        if (!selected) return;
        reading.at = System.currentTimeMillis();
        reading.address = address;
        reading.rssi = result.getRssi();
        last = reading;
        lastPacketAt = System.currentTimeMillis();
        Prefs.setSensorReading(app, reading.tempC, reading.humidity,
                reading.battery, reading.at);
        dispatch(reading);
    }

    private void dispatch(MiBeacon.Reading reading) {
        worker.execute(() -> {
            for (Listener listener : listeners) {
                try {
                    listener.onReading(reading);
                } catch (Throwable t) {
                    LogStore.add(app, "cabin sensor listener failed: " + t);
                }
            }
        });
    }
}
