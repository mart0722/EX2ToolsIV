package com.ex2tools.phone;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

final class JournalStore {
    private JournalStore() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences("ex2_phone_journal", Context.MODE_PRIVATE);
    }

    static synchronized void save(Context c, JSONObject payload) {
        if (payload == null) return;
        JSONArray trips = payload.optJSONArray("trips");
        JSONArray charges = payload.optJSONArray("charges");
        double price = payload.optDouble("price", 0.0);
        if (!Double.isFinite(price) || price < 0.0) price = 0.0;
        long at = payload.optLong("at", System.currentTimeMillis());
        p(c).edit()
                .putString("trips", trips == null ? "[]" : trips.toString())
                .putString("charges", charges == null ? "[]" : charges.toString())
                .putFloat("price", (float) price)
                .putLong("at", at)
                .apply();
    }

    static JSONArray trips(Context c) {
        return parse(p(c).getString("trips", "[]"));
    }

    static JSONArray charges(Context c) {
        return parse(p(c).getString("charges", "[]"));
    }

    static double price(Context c) {
        float value = p(c).getFloat("price", 0f);
        return Float.isFinite(value) ? Math.max(0.0, value) : 0.0;
    }

    static long syncedAt(Context c) {
        return p(c).getLong("at", 0L);
    }

    static JSONObject findTrip(Context c, long startMs) {
        return find(trips(c), startMs);
    }

    static JSONObject findCharge(Context c, long startMs) {
        return find(charges(c), startMs);
    }

    private static JSONObject find(JSONArray arr, long startMs) {
        if (arr == null || startMs <= 0L) return null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item != null && JournalMath.optLong(item, "startMs", 0L) == startMs) {
                return item;
            }
        }
        return null;
    }

    private static JSONArray parse(String raw) {
        try {
            return new JSONArray(raw == null ? "[]" : raw);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }
}
