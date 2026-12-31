package com.ex2tools.phone;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Держит Wi‑Fi TCP канал на ГУ: уведомления и общий буфер. */
public final class PhoneRelayService extends Service {

    public static final String ACTION_NOTIFY = "com.ex2tools.phone.NOTIFY";
    public static final String ACTION_CLIP = "com.ex2tools.phone.CLIP";
    public static final String ACTION_ROUTE = "com.ex2tools.phone.ROUTE";
    public static final String EXTRA_URL = "url";
    public static final String ACTION_START = "com.ex2tools.phone.START";
    public static final String ACTION_STOP = "com.ex2tools.phone.STOP";
    public static final String ACTION_WATCHDOG = "com.ex2tools.phone.WATCHDOG";
    public static final String EXTRA_JSON = "json";
    public static final String EXTRA_TEXT = "text";
    public static final String ACTION_STATUS = "com.ex2tools.phone.STATUS";
    public static final String EXTRA_STATUS = "status";
    public static final String ACTION_JOURNAL = "com.ex2tools.phone.JOURNAL";

    private static final String CHANNEL = "relay";
    private static final int NOTIF_ID = 42;
    private static final long WATCHDOG_MS = 12 * 60 * 1000L;

    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(64);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private HandlerThread workerThread;
    private Handler worker;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private ClipboardManager clipboard;
    private volatile boolean applyingRemoteClip;
    private static volatile long onlineSinceMs;

    static boolean acceptingNotifies() {
        return onlineSinceMs > 0L;
    }

    static long onlineSinceMs() {
        return onlineSinceMs;
    }

    public static void start(Context c) {
        Intent i = new Intent(c, PhoneRelayService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void stop(Context c) {
        c.startService(new Intent(c, PhoneRelayService.class).setAction(ACTION_STOP));
    }

    public static void sendRoute(Context c, String url) {
        Intent i = new Intent(c, PhoneRelayService.class)
                .setAction(ACTION_ROUTE)
                .putExtra(EXTRA_URL, url);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    public static void sendClip(Context c, String text) {
        Intent i = new Intent(c, PhoneRelayService.class)
                .setAction(ACTION_CLIP)
                .putExtra(EXTRA_TEXT, text);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        workerThread = new HandlerThread("phone-relay");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        startFg();
        acquireLocks();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            PhonePrefs.setEnabled(this, false);
            running.set(false);
            cancelWatchdog();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_NOTIFY.equals(action) && intent != null) {
            String json = intent.getStringExtra(EXTRA_JSON);
            if (json != null && PhonePrefs.enabled(this) && acceptingNotifies()) {
                queue.offer(json);
            }
        }
        if (ACTION_CLIP.equals(action) && intent != null) {
            String text = intent.getStringExtra(EXTRA_TEXT);
            enqueueClip(text, true);
        }
        if (ACTION_ROUTE.equals(action) && intent != null) {
            enqueueRoute(intent.getStringExtra(EXTRA_URL));
        }
        if (!PhonePrefs.enabled(this) && !ACTION_NOTIFY.equals(action)
                && !ACTION_CLIP.equals(action)) {
            PhonePrefs.setEnabled(this, true);
        }
        if (PhonePrefs.enabled(this) && running.compareAndSet(false, true)) {
            worker.post(this::loop);
        }
        scheduleWatchdog();
        return START_STICKY;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (PhonePrefs.enabled(this)) {
            try {
                start(this);
            } catch (Throwable ignored) {
            }
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        running.set(false);
        onlineSinceMs = 0L;
        releaseLocks();
        if (workerThread != null) workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void loop() {
        while (running.get() && PhonePrefs.enabled(this)) {
            try {
                publish("connecting");
                runWifiSession();
            } catch (Throwable t) {
                onlineSinceMs = 0L;
                dropQueuedNotifies();
                publish("error:" + t.getClass().getSimpleName());
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        onlineSinceMs = 0L;
        dropQueuedNotifies();
        publish("idle");
        stopForeground(true);
        stopSelf();
    }

    private void runWifiSession() throws Exception {
        String host = PhonePrefs.host(this);
        if (host == null || host.isEmpty()) throw new IllegalStateException("no host");
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, RelayProtocol.PORT), 5000);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            PrintWriter out = new PrintWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8));
            out.println(RelayProtocol.helloJson(Build.MODEL));
            out.println(RelayProtocol.journalGetJson());
            dropQueuedNotifies();
            onlineSinceMs = System.currentTimeMillis();
            publish("online:wifi:" + host);
            Thread reader = new Thread(() -> readLoop(in), "phone-relay-in");
            reader.start();
            try {
                pump(out);
            } finally {
                onlineSinceMs = 0L;
                dropQueuedNotifies();
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
                try {
                    reader.join(500L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private void readLoop(BufferedReader in) {
        try {
            String line;
            while (running.get() && (line = in.readLine()) != null) {
                onIncoming(line);
            }
        } catch (Throwable ignored) {
        }
    }

    private void onIncoming(String line) {
        JSONObject journal = RelayProtocol.journalPayload(line);
        if (journal != null) {
            JournalStore.save(this, journal);
            sendBroadcast(new Intent(ACTION_JOURNAL).setPackage(getPackageName()));
            publish("journal:in");
            return;
        }
        String text = RelayProtocol.clipText(line);
        if (text == null) return;
        if (!PhonePrefs.clipboard(this)) return;
        String id = RelayProtocol.clipId(line);
        if (id != null && id.equals(PhonePrefs.lastClipId(this))) return;
        PhonePrefs.setLastClipId(this, id);
        applyingRemoteClip = true;
        try {
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("MyEX2", text));
            }
        } catch (Throwable ignored) {
        } finally {
            applyingRemoteClip = false;
        }
        publish("clip:in");
    }

    private void pump(PrintWriter out) throws InterruptedException {
        long lastPing = SystemClock.elapsedRealtime();
        while (running.get() && PhonePrefs.enabled(this)) {
            String json = queue.poll(500L, TimeUnit.MILLISECONDS);
            if (json != null) {
                out.println(json);
                if (out.checkError()) throw new IllegalStateException("write failed");
            }
            long now = SystemClock.elapsedRealtime();
            if (now - lastPing > 15_000L) {
                out.println("{\"v\":1,\"t\":\"ping\"}");
                lastPing = now;
                if (out.checkError()) throw new IllegalStateException("ping failed");
            }
        }
    }

    private void dropQueuedNotifies() {
        queue.removeIf(RelayProtocol::isNotifyJson);
    }

    private void enqueueRoute(String url) {
        if (url == null) return;
        String trimmed = url.trim();
        if (trimmed.isEmpty()) return;
        queue.offer(RelayProtocol.routeJson(trimmed));
    }

    private void enqueueClip(String text, boolean force) {
        if (text == null) return;
        String trimmed = text.trim();
        if (trimmed.isEmpty() || !PhonePrefs.clipboard(this)) return;
        String id = RelayProtocol.clipHash(trimmed);
        if (!force && id.equals(PhonePrefs.lastClipId(this))) return;
        PhonePrefs.setLastClipId(this, id);
        queue.offer(RelayProtocol.clipJson(trimmed, id, "phone"));
    }

    private void publish(String status) {
        Intent i = new Intent(ACTION_STATUS).setPackage(getPackageName())
                .putExtra(EXTRA_STATUS, status);
        sendBroadcast(i);
    }

    private void startFg() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, "MyEX2",
                    NotificationManager.IMPORTANCE_LOW));
        }
        startForeground(NOTIF_ID, buildNotification());
    }

    private Notification buildNotification() {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_phone)
                .setContentTitle(getString(R.string.fg_title))
                .setContentText(getString(R.string.fg_text))
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void acquireLocks() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ex2:phone");
                wakeLock.setReferenceCounted(false);
                wakeLock.acquire();
            }
        } catch (Throwable ignored) {
        }
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null) {
                wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ex2:wifi");
                wifiLock.setReferenceCounted(false);
                wifiLock.acquire();
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseLocks() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {
        }
        try {
            if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
        } catch (Throwable ignored) {
        }
    }

    private void scheduleWatchdog() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = watchdogPi();
            long at = SystemClock.elapsedRealtime() + WATCHDOG_MS;
            if (Build.VERSION.SDK_INT >= 23) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
        } catch (Throwable ignored) {
        }
    }

    private void cancelWatchdog() {
        try {
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) am.cancel(watchdogPi());
        } catch (Throwable ignored) {
        }
    }

    private PendingIntent watchdogPi() {
        Intent i = new Intent(this, PhoneWatchdogReceiver.class).setAction(ACTION_WATCHDOG);
        return PendingIntent.getBroadcast(this, 7, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
