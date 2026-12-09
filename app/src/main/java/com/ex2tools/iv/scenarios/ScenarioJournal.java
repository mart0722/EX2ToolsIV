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
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Журнал последних запусков сценариев. */
public final class ScenarioJournal {

    private static final String FILE = "scenario_journal.json";
    private static final int LIMIT = 100;
    private static final Object LOCK = new Object();

    public static final class Entry {
        public final long time;
        public final String scenario;
        public final String trigger;
        public final String result;
        public final String message;

        Entry(long time, String scenario, String trigger, String result, String message) {
            this.time = time;
            this.scenario = scenario;
            this.trigger = trigger;
            this.result = result;
            this.message = message;
        }

        public String line(Context c) {
            String stamp = new SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault())
                    .format(new Date(time));
            String text = stamp + "  " + scenario + "  [" + result + "]";
            if (message != null && !message.isEmpty()) text += "  " + message;
            return text;
        }
    }

    private ScenarioJournal() {
    }

    public static void add(Context c, String scenario, String trigger,
                           String result, String message) {
        synchronized (LOCK) {
            List<Entry> entries = read(c);
            entries.add(0, new Entry(System.currentTimeMillis(),
                    scenario == null ? "" : scenario,
                    trigger == null ? "" : trigger,
                    result == null ? "" : result,
                    message == null ? "" : message));
            while (entries.size() > LIMIT) entries.remove(entries.size() - 1);
            write(c, entries);
        }
    }

    public static List<Entry> load(Context c) {
        synchronized (LOCK) {
            return read(c);
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) {
            write(c, new ArrayList<>());
        }
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    private static List<Entry> read(Context c) {
        List<Entry> out = new ArrayList<>();
        File file = file(c);
        if (!file.exists()) return out;
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) buffer.write(chunk, 0, read);
            JSONObject root = new JSONObject(buffer.toString(StandardCharsets.UTF_8.name()));
            JSONArray array = root.optJSONArray("entries");
            if (array == null) return out;
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                out.add(new Entry(item.optLong("time", 0L),
                        item.optString("scenario", ""),
                        item.optString("trigger", ""),
                        item.optString("result", ""),
                        item.optString("message", "")));
            }
        } catch (Throwable t) {
            LogStore.add(c, "scenario journal: load failed: " + t);
        }
        return out;
    }

    private static void write(Context c, List<Entry> entries) {
        File file = file(c);
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        try {
            JSONObject root = new JSONObject();
            JSONArray array = new JSONArray();
            for (Entry entry : entries) {
                JSONObject item = new JSONObject();
                item.put("time", entry.time);
                item.put("scenario", entry.scenario);
                item.put("trigger", entry.trigger);
                item.put("result", entry.result);
                item.put("message", entry.message);
                array.put(item);
            }
            root.put("entries", array);
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) {
                file.delete();
                tmp.renameTo(file);
            }
        } catch (Throwable t) {
            LogStore.add(c, "scenario journal: save failed: " + t);
            tmp.delete();
        }
    }
}
