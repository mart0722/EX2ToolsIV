package com.ex2tools.iv.phone;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Линейный JSON-протокол MyEX2 v1 (Wi‑Fi TCP).
 * Одна строка = одно сообщение, UTF-8, заканчивается {@code \n}.
 */
public final class PhoneMirrorProtocol {

    public static final int PORT = 17321;
    public static final String NSD_TYPE = "_ex2-notify._tcp.";
    public static final String NSD_NAME = "EX2ToolsIV";

    private PhoneMirrorProtocol() {
    }

    public static PhoneNotifItem parseNotifyLine(String line) {
        if (line == null) return null;
        String trimmed = line.trim();
        if (trimmed.isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(trimmed);
            String type = o.optString("t", "notify");
            if ("ping".equals(type) || "hello".equals(type) || "bye".equals(type)
                    || "journal".equals(type) || "journal_get".equals(type)
                    || "route".equals(type)) {
                return null;
            }
            if (!"notify".equals(type) && o.has("t")) {
                return null;
            }
            String app = o.optString("app", o.optString("pkg", "Телефон"));
            String title = o.optString("title", "");
            String body = o.optString("body", o.optString("text", ""));
            if (title.isEmpty() && body.isEmpty()) return null;
            if (title.isEmpty()) title = app;
            String time = o.optString("time", "");
            Bitmap icon = decodeIcon(o.optString("icon", ""));
            return new PhoneNotifItem(app, title, body, time, icon);
        } catch (Throwable t) {
            return null;
        }
    }

    public static String dedupeKey(String line) {
        if (line == null) return "";
        try {
            JSONObject o = new JSONObject(line.trim());
            String key = o.optString("key", "");
            if (!key.isEmpty()) return key;
            return o.optString("pkg", "") + "|" + o.optString("id", "")
                    + "|" + o.optString("title", "") + "|" + o.optString("body", "");
        } catch (Throwable t) {
            return line.trim();
        }
    }

    public static final int CLIP_MAX = 32_000;

    public static String clipJson(String text, String id, String src) {
        try {
            String body = text == null ? "" : text;
            if (body.length() > CLIP_MAX) body = body.substring(0, CLIP_MAX);
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "clip")
                    .put("text", body)
                    .put("id", id == null ? "" : id)
                    .put("src", src == null ? "" : src)
                    .toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"clip\",\"text\":\"\"}";
        }
    }

    public static String clipText(String line) {
        try {
            JSONObject o = new JSONObject(line.trim());
            if (!"clip".equals(o.optString("t"))) return null;
            return o.optString("text", "");
        } catch (Throwable t) {
            return null;
        }
    }

    public static String clipId(String line) {
        try {
            return new JSONObject(line.trim()).optString("id", "");
        } catch (Throwable t) {
            return "";
        }
    }

    public static String clipHash(String text) {
        if (text == null) return "0";
        return Integer.toHexString(text.hashCode());
    }

    public static String routeUrl(String line) {
        if (line == null) return null;
        try {
            JSONObject o = new JSONObject(line.trim());
            if (!"route".equals(o.optString("t"))) return null;
            String url = o.optString("url", "");
            return url.isEmpty() ? null : url;
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean wantsJournal(String line) {
        if (line == null) return false;
        try {
            String type = new JSONObject(line.trim()).optString("t", "");
            return "hello".equals(type) || "journal_get".equals(type);
        } catch (Throwable t) {
            return false;
        }
    }

    public static String journalJson(JSONArray trips, JSONArray charges, double price) {
        try {
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "journal")
                    .put("at", System.currentTimeMillis())
                    .put("price", Double.isFinite(price) ? price : 0.0)
                    .put("trips", trips == null ? new JSONArray() : trips)
                    .put("charges", charges == null ? new JSONArray() : charges)
                    .toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"journal\",\"trips\":[],\"charges\":[]}";
        }
    }

    public static String helloJson(String deviceName, String platform) {
        try {
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "hello")
                    .put("name", deviceName == null ? "" : deviceName)
                    .put("platform", platform == null ? "android" : platform)
                    .toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"hello\"}";
        }
    }

    public static String notifyJson(String app, String title, String body,
                                    String pkg, String id, String key) {
        return notifyJson(app, title, body, pkg, id, key, null);
    }

    public static String notifyJson(String app, String title, String body,
                                    String pkg, String id, String key, String iconB64) {
        try {
            JSONObject o = new JSONObject()
                    .put("v", 1)
                    .put("t", "notify")
                    .put("app", app == null ? "" : app)
                    .put("title", title == null ? "" : title)
                    .put("body", body == null ? "" : body)
                    .put("pkg", pkg == null ? "" : pkg)
                    .put("id", id == null ? "" : id)
                    .put("key", key == null ? "" : key);
            if (iconB64 != null && !iconB64.isEmpty()) {
                o.put("icon", iconB64);
            }
            return o.toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"notify\",\"title\":\"?\"}";
        }
    }

    private static Bitmap decodeIcon(String b64) {
        if (b64 == null || b64.isEmpty()) return null;
        try {
            byte[] raw = Base64.decode(b64, Base64.DEFAULT);
            if (raw == null || raw.length == 0) return null;
            return BitmapFactory.decodeByteArray(raw, 0, raw.length);
        } catch (Throwable t) {
            return null;
        }
    }
}
