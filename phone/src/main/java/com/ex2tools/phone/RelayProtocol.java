package com.ex2tools.phone;

import org.json.JSONArray;
import org.json.JSONObject;

/** Копия протокола MyEX2 v1 (должен совпадать с ГУ). */
public final class RelayProtocol {
    public static final int PORT = 17321;
    public static final String NSD_TYPE = "_ex2-notify._tcp.";
    public static final int CLIP_MAX = 32_000;

    private RelayProtocol() {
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
                    .put("app", nz(app))
                    .put("title", nz(title))
                    .put("body", nz(body))
                    .put("pkg", nz(pkg))
                    .put("id", nz(id))
                    .put("key", nz(key));
            if (iconB64 != null && !iconB64.isEmpty()) {
                o.put("icon", iconB64);
            }
            return o.toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"notify\",\"title\":\"?\"}";
        }
    }

    public static String journalGetJson() {
        return "{\"v\":1,\"t\":\"journal_get\"}";
    }

    public static boolean isNotifyJson(String json) {
        if (json == null) return false;
        try {
            return "notify".equals(new JSONObject(json).optString("t", "notify"));
        } catch (Throwable t) {
            return json.contains("\"t\":\"notify\"");
        }
    }

    public static String routeJson(String url) {
        try {
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "route")
                    .put("url", nz(url))
                    .toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"route\",\"url\":\"\"}";
        }
    }

    public static JSONObject journalPayload(String line) {
        try {
            JSONObject o = new JSONObject(line.trim());
            if (!"journal".equals(o.optString("t"))) return null;
            if (!o.has("trips")) o.put("trips", new JSONArray());
            if (!o.has("charges")) o.put("charges", new JSONArray());
            return o;
        } catch (Throwable t) {
            return null;
        }
    }

    public static String helloJson(String name) {
        try {
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "hello")
                    .put("name", nz(name))
                    .put("platform", "android")
                    .toString();
        } catch (Throwable t) {
            return "{\"v\":1,\"t\":\"hello\",\"platform\":\"android\"}";
        }
    }

    public static String clipJson(String text, String id, String src) {
        try {
            String body = text == null ? "" : text;
            if (body.length() > CLIP_MAX) body = body.substring(0, CLIP_MAX);
            return new JSONObject()
                    .put("v", 1)
                    .put("t", "clip")
                    .put("text", body)
                    .put("id", nz(id))
                    .put("src", nz(src))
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

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
