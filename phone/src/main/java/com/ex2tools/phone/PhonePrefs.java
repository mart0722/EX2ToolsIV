package com.ex2tools.phone;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class PhonePrefs {
    private PhonePrefs() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("ex2_phone", Context.MODE_PRIVATE);
    }

    static String host(Context c) {
        return p(c).getString("host", "");
    }

    static void setHost(Context c, String host) {
        p(c).edit().putString("host", host == null ? "" : host.trim()).apply();
    }

    static boolean enabled(Context c) {
        return p(c).getBoolean("enabled", false);
    }

    static void setEnabled(Context c, boolean v) {
        p(c).edit().putBoolean("enabled", v).apply();
    }

    static boolean clipboard(Context c) {
        return p(c).getBoolean("clipboard", true);
    }

    static void setClipboard(Context c, boolean v) {
        p(c).edit().putBoolean("clipboard", v).apply();
    }

    static String lastClipId(Context c) {
        return p(c).getString("last_clip_id", "");
    }

    static void setLastClipId(Context c, String id) {
        p(c).edit().putString("last_clip_id", id == null ? "" : id).apply();
    }

    static boolean notifyAllowed(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        return !blockedNotifyApps(c).contains(pkg);
    }

    static void setNotifyAllowed(Context c, String pkg, boolean allowed) {
        if (pkg == null || pkg.isEmpty()) return;
        Set<String> blocked = new HashSet<>(blockedNotifyApps(c));
        if (allowed) blocked.remove(pkg);
        else blocked.add(pkg);
        p(c).edit().putStringSet("notify_blocked", blocked).apply();
    }

    static int blockedNotifyCount(Context c) {
        return blockedNotifyApps(c).size();
    }

    private static Set<String> blockedNotifyApps(Context c) {
        Set<String> stored = p(c).getStringSet("notify_blocked", null);
        if (stored == null || stored.isEmpty()) return Collections.emptySet();
        return stored;
    }
}
