package com.ex2tools.iv.scenarios;

import android.content.Context;

import com.ex2tools.iv.LogStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** Хранение сценариев в отдельном JSON-файле. */
public final class ScenarioStore {

    private static final String FILE = "scenarios.json";
    private static final int VERSION = 1;
    private static final Object LOCK = new Object();

    private ScenarioStore() {
    }

    public static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    public static List<Scenario> load(Context c) {
        synchronized (LOCK) {
            File file = file(c);
            if (!file.exists()) return new ArrayList<>();
            try (InputStream in = new FileInputStream(file)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                String raw = out.toString(StandardCharsets.UTF_8.name());
                return parse(new JSONObject(raw));
            } catch (Throwable t) {
                LogStore.add(c, "scenarios: load failed: " + t);
                return new ArrayList<>();
            }
        }
    }

    public static void save(Context c, List<Scenario> scenarios) {
        synchronized (LOCK) {
            File file = file(c);
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(rootJson(scenarios).toString(2).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } catch (Throwable t) {
                LogStore.add(c, "scenarios: save failed: " + t);
                tmp.delete();
                return;
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                if (!tmp.renameTo(file)) {
                    LogStore.add(c, "scenarios: rename failed");
                }
            }
            ScenarioService.sync(c);
        }
    }

    public static String exportJson(Context c, List<Scenario> scenarios) {
        try {
            JSONObject root = rootJson(scenarios);
            root.put("variables", ScenarioVariables.toJson(c));
            return root.toString(2);
        } catch (Throwable t) {
            return "{}";
        }
    }

    public static List<Scenario> importJson(Context c, String raw) {
        try {
            JSONObject root = new JSONObject(raw);
            JSONObject variables = root.optJSONObject("variables");
            if (variables != null) ScenarioVariables.applyJson(c, variables);
            return parse(root);
        } catch (Throwable t) {
            LogStore.add(c, "scenarios: import failed: " + t);
            return new ArrayList<>();
        }
    }

    private static JSONObject rootJson(List<Scenario> scenarios) {
        JSONObject root = new JSONObject();
        try {
            root.put("version", VERSION);
            JSONArray array = new JSONArray();
            if (scenarios != null) {
                for (Scenario scenario : scenarios) {
                    if (scenario != null) array.put(scenario.toJson());
                }
            }
            root.put("scenarios", array);
        } catch (Throwable ignored) {
        }
        return root;
    }

    private static List<Scenario> parse(JSONObject root) {
        List<Scenario> out = new ArrayList<>();
        if (root == null) return out;
        JSONArray array = root.optJSONArray("scenarios");
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            Scenario scenario = Scenario.fromJson(array.optJSONObject(i));
            if (scenario != null) out.add(scenario);
        }
        return out;
    }
}
