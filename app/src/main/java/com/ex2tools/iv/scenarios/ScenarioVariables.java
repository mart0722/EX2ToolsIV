package com.ex2tools.iv.scenarios;

import android.content.Context;

import com.ex2tools.iv.LogStore;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Глобальные переменные сценариев. Хранятся отдельным JSON-файлом. */
public final class ScenarioVariables {

    private static final String FILE = "scenario_vars.json";
    private static final Object LOCK = new Object();
    private static Map<String, String> cache;

    private ScenarioVariables() {
    }

    public static Map<String, String> load(Context c) {
        synchronized (LOCK) {
            if (cache == null) cache = read(c);
            return new LinkedHashMap<>(cache);
        }
    }

    public static String get(Context c, String name) {
        if (name == null) return "";
        synchronized (LOCK) {
            if (cache == null) cache = read(c);
            return cache.getOrDefault(name, "");
        }
    }

    public static void set(Context c, String name, String value) {
        if (name == null || name.trim().isEmpty()) return;
        synchronized (LOCK) {
            if (cache == null) cache = read(c);
            cache.put(name.trim(), value == null ? "" : value);
            write(c, cache);
        }
    }

    public static JSONObject toJson(Context c) {
        JSONObject out = new JSONObject();
        synchronized (LOCK) {
            if (cache == null) cache = read(c);
            for (Map.Entry<String, String> entry : cache.entrySet()) {
                try {
                    out.put(entry.getKey(), entry.getValue());
                } catch (Throwable ignored) {
                }
            }
        }
        return out;
    }

    public static void applyJson(Context c, JSONObject in) {
        if (in == null) return;
        synchronized (LOCK) {
            Map<String, String> map = new LinkedHashMap<>();
            Iterator<String> keys = in.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                map.put(key, in.optString(key, ""));
            }
            cache = map;
            write(c, map);
        }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    private static Map<String, String> read(Context c) {
        Map<String, String> out = new LinkedHashMap<>();
        File file = file(c);
        if (!file.exists()) return out;
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) buffer.write(chunk, 0, read);
            JSONObject root = new JSONObject(buffer.toString(StandardCharsets.UTF_8.name()));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                out.put(key, root.optString(key, ""));
            }
        } catch (Throwable t) {
            LogStore.add(c, "scenario vars: load failed: " + t);
        }
        return out;
    }

    private static void write(Context c, Map<String, String> map) {
        File file = file(c);
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, String> entry : map.entrySet()) {
                root.put(entry.getKey(), entry.getValue());
            }
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                if (!tmp.renameTo(file)) {
                    LogStore.add(c, "scenario vars: rename failed");
                }
            }
        } catch (Throwable t) {
            LogStore.add(c, "scenario vars: save failed: " + t);
            tmp.delete();
        }
    }
}
