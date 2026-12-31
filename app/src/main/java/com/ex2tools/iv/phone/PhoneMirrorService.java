package com.ex2tools.iv.phone;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.journey.TripStore;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Приём уведомлений и общего буфера с телефона по Wi‑Fi TCP :{@link PhoneMirrorProtocol#PORT}. */
public final class PhoneMirrorService extends Service {

    private static final String CHANNEL = "handset_relay";
    private static final int NOTIFICATION_ID = 17321;
    private static final long DEDUPE_MS = 2500L;
    public static final String ACTION_JOURNAL = "com.ex2tools.iv.JOURNAL";

    private static volatile PhoneMirrorService instance;
    private static final Object PEER_LOCK = new Object();

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentHashMap<String, Long> recent = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<PrintWriter> peers = new CopyOnWriteArrayList<>();
    private final Handler main = new Handler(android.os.Looper.getMainLooper());

    private HandlerThread ioThread;
    private Handler io;
    private ExecutorService clients;
    private PhoneOverlay overlay;
    private ServerSocket tcpServer;
    private NsdManager nsd;
    private NsdManager.RegistrationListener nsdListener;
    private volatile String lastPeer = "";
    private ClipboardManager clipboard;
    private volatile boolean applyingRemoteClip;
    private volatile String lastClipId = "";

    private final ClipboardManager.OnPrimaryClipChangedListener clipListener = this::onLocalClip;

    public static void pushJournal(Context context) {
        PhoneMirrorService svc = instance;
        if (svc == null || context == null) return;
        if (!Prefs.phoneMirror(context)) return;
        if (svc.io != null) svc.io.post(svc::sendJournalToPeers);
        else svc.sendJournalToPeers();
    }

    public static void dismissBanner() {
        PhoneMirrorService svc = instance;
        if (svc != null && svc.overlay != null) svc.overlay.hideNow();
    }

    public static void sync(Context context) {
        Intent intent = new Intent(context, PhoneMirrorService.class);
        if (Prefs.phoneMirror(context)) {
            try {
                ContextCompat.startForegroundService(context, intent);
            } catch (Throwable t) {
                LogStore.add(context, "handset relay start: " + t);
            }
        } else {
            try {
                context.stopService(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    public static String wifiIpv4(Context context) {
        try {
            WifiManager wm = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "";
            WifiInfo info = wm.getConnectionInfo();
            if (info == null) return "";
            int ip = info.getIpAddress();
            if (ip == 0) return "";
            return String.format(java.util.Locale.US, "%d.%d.%d.%d",
                    ip & 0xff, (ip >> 8) & 0xff, (ip >> 16) & 0xff, (ip >> 24) & 0xff);
        } catch (Throwable t) {
            return "";
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ioThread = new HandlerThread("handset-relay-io");
        ioThread.start();
        io = new Handler(ioThread.getLooper());
        clients = Executors.newCachedThreadPool();
        overlay = new PhoneOverlay(this);
        clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            try {
                clipboard.addPrimaryClipChangedListener(clipListener);
            } catch (Throwable ignored) {
            }
        }
        startForegroundNotificationBk8f01();
        instance = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!Prefs.phoneMirror(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null && ACTION_JOURNAL.equals(intent.getAction())) {
            if (io != null) io.post(this::sendJournalToPeers);
            else sendJournalToPeers();
        }
        if (running.compareAndSet(false, true)) {
            io.post(this::startListenersBk4e22);
        }
        updateNotificationBk9aa0();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (instance == this) instance = null;
        running.set(false);
        if (clipboard != null) {
            try {
                clipboard.removePrimaryClipChangedListener(clipListener);
            } catch (Throwable ignored) {
            }
        }
        stopListenersBk6c11();
        if (overlay != null) overlay.destroy();
        if (clients != null) clients.shutdownNow();
        if (ioThread != null) ioThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startListenersBk4e22() {
        startTcpBk1d80();
        startNsdBk3f02();
        LogStore.add(this, "handset relay listening tcp=:" + PhoneMirrorProtocol.PORT
                + " ip=" + wifiIpv4(this));
        main.post(this::updateNotificationBk9aa0);
    }

    private void stopListenersBk6c11() {
        unregisterNsdBk5a10();
        try {
            if (tcpServer != null) tcpServer.close();
        } catch (Throwable ignored) {
        }
        tcpServer = null;
        peers.clear();
    }

    private void startTcpBk1d80() {
        try {
            tcpServer = new ServerSocket(PhoneMirrorProtocol.PORT, 8,
                    InetAddress.getByName("0.0.0.0"));
            clients.execute(() -> {
                while (running.get()) {
                    try {
                        Socket socket = tcpServer.accept();
                        clients.execute(() -> handleSocketBk0b33(socket, "wifi"));
                    } catch (Throwable t) {
                        if (running.get()) {
                            LogStore.add(this, "handset tcp accept: " + t);
                        }
                        break;
                    }
                }
            });
        } catch (Throwable t) {
            LogStore.add(this, "handset tcp listen failed: " + t);
        }
    }

    private void startNsdBk3f02() {
        try {
            nsd = (NsdManager) getSystemService(NSD_SERVICE);
            if (nsd == null) return;
            NsdServiceInfo info = new NsdServiceInfo();
            info.setServiceName(PhoneMirrorProtocol.NSD_NAME);
            info.setServiceType(PhoneMirrorProtocol.NSD_TYPE);
            info.setPort(PhoneMirrorProtocol.PORT);
            nsdListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo serviceInfo) {
                    LogStore.add(PhoneMirrorService.this, "handset nsd registered");
                }
                @Override public void onRegistrationFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    LogStore.add(PhoneMirrorService.this, "handset nsd fail " + errorCode);
                }
                @Override public void onServiceUnregistered(NsdServiceInfo serviceInfo) { }
                @Override public void onUnregistrationFailed(NsdServiceInfo serviceInfo, int errorCode) { }
            };
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, nsdListener);
        } catch (Throwable t) {
            LogStore.add(this, "handset nsd: " + t);
        }
    }

    private void unregisterNsdBk5a10() {
        if (nsd == null || nsdListener == null) return;
        try {
            nsd.unregisterService(nsdListener);
        } catch (Throwable ignored) {
        }
        nsdListener = null;
    }

    private void handleSocketBk0b33(Socket socket, String via) {
        PrintWriter out = null;
        try {
            socket.setTcpNoDelay(true);
            lastPeer = socket.getInetAddress() != null
                    ? socket.getInetAddress().getHostAddress() : via;
            main.post(this::updateNotificationBk9aa0);
            out = new PrintWriter(new OutputStreamWriter(
                    socket.getOutputStream(), StandardCharsets.UTF_8), true);
            peers.add(out);
            readLinesBk8d55(new BufferedReader(new InputStreamReader(
                    socket.getInputStream(), StandardCharsets.UTF_8)), via + ":" + lastPeer);
        } catch (Throwable t) {
            LogStore.add(this, "handset wifi client: " + t);
        } finally {
            if (out != null) peers.remove(out);
            try {
                socket.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void readLinesBk8d55(BufferedReader reader, String peer) throws Exception {
        LogStore.add(this, "handset peer connected " + peer);
        String line;
        while (running.get() && (line = reader.readLine()) != null) {
            onLineBk9f66(line);
        }
        LogStore.add(this, "handset peer closed " + peer);
    }

    private void onLineBk9f66(String line) {
        if (PhoneMirrorProtocol.wantsJournal(line)) {
            sendJournalToPeers();
            return;
        }
        String clip = PhoneMirrorProtocol.clipText(line);
        if (clip != null) {
            applyRemoteClip(clip, PhoneMirrorProtocol.clipId(line));
            return;
        }
        String route = PhoneMirrorProtocol.routeUrl(line);
        if (route != null) {
            openRoute(route);
            return;
        }
        String key = PhoneMirrorProtocol.dedupeKey(line);
        long now = SystemClock.elapsedRealtime();
        Long prev = recent.put(key, now);
        if (prev != null && now - prev < DEDUPE_MS) return;
        pruneRecentBk2a01(now);
        PhoneNotifItem item = PhoneMirrorProtocol.parseNotifyLine(line);
        if (item == null) return;
        LogStore.add(this, "handset notify [" + item.app + "] " + item.title);
        if (overlay != null) overlay.show(item);
    }

    private void openRoute(String url) {
        main.post(() -> {
            boolean ok = YandexRoute.open(this, url);
            Toast.makeText(this, ok ? R.string.phone_route_opened : R.string.phone_route_failed,
                    Toast.LENGTH_SHORT).show();
        });
    }

    private void applyRemoteClip(String text, String id) {
        if (!Prefs.phoneClipboard(this)) return;
        if (text == null) return;
        if (id != null && id.equals(lastClipId)) return;
        lastClipId = id == null ? PhoneMirrorProtocol.clipHash(text) : id;
        applyingRemoteClip = true;
        main.post(() -> {
            try {
                if (clipboard != null) {
                    clipboard.setPrimaryClip(ClipData.newPlainText("EX2", text));
                }
                Toast.makeText(this, R.string.phone_clipboard_in, Toast.LENGTH_SHORT).show();
                LogStore.add(this, "handset clip in " + text.length() + " chars");
            } catch (Throwable t) {
                LogStore.add(this, "handset clip apply: " + t);
            } finally {
                applyingRemoteClip = false;
            }
        });
    }

    private void onLocalClip() {
        if (applyingRemoteClip) return;
        if (!Prefs.phoneMirror(this) || !Prefs.phoneClipboard(this)) return;
        if (peers.isEmpty() || clipboard == null) return;
        try {
            if (!clipboard.hasPrimaryClip()) return;
            ClipData data = clipboard.getPrimaryClip();
            if (data == null || data.getItemCount() == 0) return;
            CharSequence cs = data.getItemAt(0).coerceToText(this);
            if (cs == null) return;
            String text = cs.toString().trim();
            if (text.isEmpty()) return;
            String id = PhoneMirrorProtocol.clipHash(text);
            if (id.equals(lastClipId)) return;
            lastClipId = id;
            String json = PhoneMirrorProtocol.clipJson(text, id, "gu");
            sendToPeers(json);
            LogStore.add(this, "handset clip out " + text.length() + " chars");
        } catch (Throwable t) {
            LogStore.add(this, "handset clip local: " + t);
        }
    }

    private void sendJournalToPeers() {
        if (peers.isEmpty()) return;
        String json = PhoneMirrorProtocol.journalJson(
                TripStore.trips(this), TripStore.charges(this), TripStore.price(this));
        sendToPeers(json);
        LogStore.add(this, "handset journal out " + json.length() + " chars");
    }

    private void sendToPeers(String json) {
        if (json == null) return;
        synchronized (PEER_LOCK) {
            for (PrintWriter out : peers) {
                try {
                    out.println(json);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private void pruneRecentBk2a01(long now) {
        if (recent.size() < 64) return;
        recent.entrySet().removeIf(e -> now - e.getValue() > 30_000L);
    }

    private void startForegroundNotificationBk8f01() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL,
                    getString(R.string.phone_relay_enable), NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        startForeground(NOTIFICATION_ID, buildNotificationBk4c88());
    }

    private void updateNotificationBk9aa0() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotificationBk4c88());
    }

    private Notification buildNotificationBk4c88() {
        String ip = wifiIpv4(this);
        String text = ip.isEmpty()
                ? getString(R.string.phone_relay_listening_no_ip, PhoneMirrorProtocol.PORT)
                : getString(R.string.phone_relay_listening, ip, PhoneMirrorProtocol.PORT);
        if (lastPeer != null && !lastPeer.isEmpty()) {
            text = text + " · " + lastPeer;
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_apps)
                .setContentTitle(getString(R.string.phone_relay_enable))
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }
}
