package com.ex2tools.iv.phone;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.provider.Settings;

import androidx.core.content.ContextCompat;

import java.util.UUID;

/** Проверки возможностей ГУ для зеркалирования уведомлений с телефона. */
public final class PhoneMirrorProbe {

    private static final UUID PROBE_UUID =
            UUID.fromString("6e2f1a10-8c4d-4b9a-9f21-a1b2c3d4e5f6");

    private PhoneMirrorProbe() {
    }

    public static String run(Context c) {
        StringBuilder out = new StringBuilder(512);
        PackageManager pm = c.getPackageManager();

        line(out, "Android", Build.VERSION.RELEASE + " / SDK " + Build.VERSION.SDK_INT);
        line(out, "ABI", Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                ? Build.SUPPORTED_ABIS[0] : "?");

        boolean bt = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH);
        boolean ble = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
        boolean wifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI);
        line(out, "Feature BT", yesNo(bt));
        line(out, "Feature BLE", yesNo(ble));
        line(out, "Feature Wi‑Fi", yesNo(wifi));

        line(out, "Perm BT", granted(c, Manifest.permission.BLUETOOTH));
        line(out, "Perm BT_ADMIN", granted(c, Manifest.permission.BLUETOOTH_ADMIN));
        line(out, "Perm BT_PRIV", granted(c, "android.permission.BLUETOOTH_PRIVILEGED"));
        line(out, "Overlay", Settings.canDrawOverlays(c) ? "да" : "нет");

        BluetoothAdapter adapter = null;
        try {
            adapter = BluetoothAdapter.getDefaultAdapter();
        } catch (Throwable t) {
            line(out, "BT adapter", "ошибка: " + t.getClass().getSimpleName());
        }
        if (adapter == null) {
            line(out, "BT adapter", "null");
        } else {
            line(out, "BT adapter", adapter.isEnabled() ? "вкл" : "выкл");
            try {
                line(out, "BT имя", safe(adapter.getName()));
            } catch (Throwable ignored) {
                line(out, "BT имя", "нет доступа");
            }
            try {
                line(out, "BLE multi-adv", yesNo(adapter.isMultipleAdvertisementSupported()));
            } catch (Throwable t) {
                line(out, "BLE multi-adv", "н/д");
            }
            try {
                line(out, "BLE offload scan", yesNo(adapter.isOffloadedFilteringSupported()));
            } catch (Throwable t) {
                line(out, "BLE offload scan", "н/д");
            }
            line(out, "RFCOMM listen", probeRfcomm(adapter));
        }

        line(out, "Wi‑Fi radio", wifiState(c));
        line(out, "Сеть Wi‑Fi", wifiConnected(c) ? "подключено" : "нет");
        line(out, "Зеркало (pref)", PrefsMirror(c) ? "вкл" : "выкл");

        out.append('\n').append("Итог:\n");
        if (wifi) {
            out.append("• Wi‑Fi канал — основной путь\n");
        } else {
            out.append("• Wi‑Fi feature нет — плохо для companion\n");
        }
        if (bt) {
            out.append("• Classic BT есть — RFCOMM возможен как запасной\n");
        } else {
            out.append("• Classic BT нет — только Wi‑Fi/другой канал\n");
        }
        if (ble) {
            out.append("• BLE есть — ANCS/GATT теоретически доступны\n");
        } else {
            out.append("• BLE нет — ANCS с iPhone отпадает\n");
        }
        return out.toString().trim();
    }

    private static String probeRfcomm(BluetoothAdapter adapter) {
        if (!adapter.isEnabled()) return "BT выкл — не пробовали";
        BluetoothServerSocket socket = null;
        try {
            socket = adapter.listenUsingRfcommWithServiceRecord("EX2PhoneProbe", PROBE_UUID);
            return "ok (listen)";
        } catch (SecurityException se) {
            return "нет права: " + se.getMessage();
        } catch (Throwable t) {
            return "ошибка: " + t.getClass().getSimpleName()
                    + (t.getMessage() != null ? " · " + t.getMessage() : "");
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String wifiState(Context c) {
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return "нет WifiManager";
            return wm.isWifiEnabled() ? "вкл" : "выкл";
        } catch (Throwable t) {
            return "ошибка";
        }
    }

    private static boolean wifiConnected(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean PrefsMirror(Context c) {
        return com.ex2tools.iv.Prefs.phoneMirror(c);
    }

    private static String granted(Context c, String perm) {
        return ContextCompat.checkSelfPermission(c, perm) == PackageManager.PERMISSION_GRANTED
                ? "да" : "нет";
    }

    private static String yesNo(boolean v) {
        return v ? "да" : "нет";
    }

    private static String safe(String s) {
        return s == null || s.isEmpty() ? "—" : s;
    }

    private static void line(StringBuilder out, String key, String value) {
        out.append(key).append(": ").append(value).append('\n');
    }
}
