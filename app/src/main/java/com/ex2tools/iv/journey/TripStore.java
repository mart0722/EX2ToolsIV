package com.ex2tools.iv.journey;

import android.content.Context;
import android.content.SharedPreferences;

import com.ex2tools.iv.LogStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Хранилище настроек и истории «Поездок» (prefs journey + vehicle_journal). */
public final class TripStore {

    private static final String PREF_SETTINGS = "journey";
    private static final String PREF_JOURNAL = "vehicle_journal";
    private static final int MAX_HISTORY = 150;
    /** Цена для активной зарядной сессии, ещё не попавшей в историю. */
    private static final String KEY_PENDING_PRICE = "pending_charge_price";
    /** Максимальная ручная сумма зарядки, BYN. */
    public static final double MAX_PAID = 1_000_000.0;

    private TripStore() {
    }

    private static SharedPreferences settings(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF_SETTINGS, Context.MODE_PRIVATE);
    }

    private static SharedPreferences journal(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF_JOURNAL, Context.MODE_PRIVATE);
    }

    public static double price(Context c) {
        float value = settings(c).getFloat("byn_per_kwh", 0f);
        if (!Float.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(JourneyMath.MAX_PRICE, JourneyMath.round(value, 2)));
    }

    public static void setPrice(Context c, double value) {
        double v = Double.isFinite(value)
                ? Math.max(0.0, Math.min(JourneyMath.MAX_PRICE, value)) : 0.0;
        settings(c).edit().putFloat("byn_per_kwh", (float) JourneyMath.round(v, 2)).apply();
        notifyPhone(c);
    }

    public static boolean record(Context c) {
        return settings(c).getBoolean("record", false);
    }

    public static void setRecord(Context c, boolean value) {
        settings(c).edit().putBoolean("record", value).commit();
    }

    public static boolean saveRoutes(Context c) {
        return settings(c).getBoolean("routes", true);
    }

    public static void setSaveRoutes(Context c, boolean value) {
        settings(c).edit().putBoolean("routes", value).apply();
    }

    public static JSONArray trips(Context c) {
        return parseArray(journal(c).getString("trips", "[]"));
    }

    public static JSONArray charges(Context c) {
        return parseArray(journal(c).getString("charges", "[]"));
    }

    private static JSONArray parseArray(String raw) {
        try {
            return new JSONArray(raw == null ? "[]" : raw);
        } catch (Throwable t) {
            return new JSONArray();
        }
    }

    public static synchronized void addTrip(Context c, JSONObject trip) {
        if (trip == null) return;
        JSONArray old = trips(c);
        JSONArray out = new JSONArray();
        out.put(trip);
        Set<Long> keep = new HashSet<>();
        long start = JourneyMath.optLong(trip, "startMs", 0L);
        if (start > 0L) keep.add(start);
        for (int i = 0; i < old.length() && out.length() < MAX_HISTORY; i++) {
            JSONObject item = old.optJSONObject(i);
            if (item == null) continue;
            out.put(item);
            long id = JourneyMath.optLong(item, "startMs", 0L);
            if (id > 0L) keep.add(id);
        }
        journal(c).edit().putString("trips", out.toString()).commit();
        TrackStorage.keepOnly(c, keep);
        notifyPhone(c);
    }

    public static synchronized void addCharge(Context c, JSONObject charge) {
        if (charge == null) return;
        JSONArray old = charges(c);
        JSONArray out = new JSONArray();
        out.put(charge);
        for (int i = 0; i < old.length() && out.length() < MAX_HISTORY; i++) {
            JSONObject item = old.optJSONObject(i);
            if (item != null) out.put(item);
        }
        SharedPreferences.Editor ed = journal(c).edit()
                .putString("charges", out.toString())
                .putString("last_charge", charge.toString());
        String pendingRaw = journal(c).getString(KEY_PENDING_PRICE, "");
        if (pendingRaw != null && !pendingRaw.isEmpty()) {
            try {
                JSONObject pending = new JSONObject(pendingRaw);
                long pStart = JourneyMath.optLong(pending, "startMs", 0L);
                double pPrice = JourneyMath.optDouble(pending, "price");
                double own = JourneyMath.optDouble(charge, "pricePerKwh");
                if (pStart == JourneyMath.optLong(charge, "startMs", 0L)
                        && !(Double.isFinite(own) && own > 0.0)
                        && Double.isFinite(pPrice) && pPrice > 0.0) {
                    charge.put("pricePerKwh", JourneyMath.round(pPrice, 2));
                    charge.remove("paid");
                    out.put(0, charge);
                    ed.putString("charges", out.toString())
                            .putString("last_charge", charge.toString());
                }
            } catch (Throwable t) {
                LogStore.add(c, "journey: pending price failed: " + t);
            }
            ed.remove(KEY_PENDING_PRICE);
        }
        ed.commit();
        notifyPhone(c);
    }

    /** Сумма (BYN) для старой записи; оставлено для совместимости. */
    public static synchronized boolean setPaid(Context c, long startMs, Double paid) {
        JSONArray arr = charges(c);
        boolean changed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            if (JourneyMath.optLong(item, "startMs", 0L) != startMs) continue;
            try {
                if (paid == null) {
                    item.remove("paid");
                } else {
                    double value = Double.isFinite(paid)
                            ? Math.max(0.0, Math.min(MAX_PAID, paid)) : 0.0;
                    item.put("paid", JourneyMath.round(value, 2));
                }
                changed = true;
            } catch (Throwable t) {
                LogStore.add(c, "journey: setPaid failed: " + t);
                return false;
            }
            break;
        }
        if (!changed) return false;
        SharedPreferences.Editor ed = journal(c).edit().putString("charges", arr.toString());
        JSONObject first = arr.optJSONObject(0);
        if (first != null) ed.putString("last_charge", first.toString());
        ed.apply();
        notifyPhone(c);
        return true;
    }

    /**
     * Цена для активной зарядной сессии (ещё не сохранённой в истории).
     * NaN — цена не задана.
     */
    public static double pendingChargePrice(Context c, long startMs) {
        String raw = journal(c).getString(KEY_PENDING_PRICE, "");
        if (raw == null || raw.isEmpty() || startMs <= 0L) return Double.NaN;
        try {
            JSONObject pending = new JSONObject(raw);
            if (JourneyMath.optLong(pending, "startMs", 0L) != startMs) return Double.NaN;
            double price = JourneyMath.optDouble(pending, "price");
            return Double.isFinite(price) && price > 0.0 ? price : Double.NaN;
        } catch (Throwable t) {
            return Double.NaN;
        }
    }

    /** Цена активной зарядки: сохраняет в запись, если она уже закрылась, иначе в pending. */
    public static synchronized boolean setLivePrice(Context c, long startMs, Double price) {
        if (startMs <= 0L) return false;
        if (updateChargePrice(c, startMs, price)) return true;
        double value = normalizeChargePrice(price);
        if (value <= 0.0) {
            String raw = journal(c).getString(KEY_PENDING_PRICE, "");
            if (raw != null && !raw.isEmpty()) {
                try {
                    JSONObject old = new JSONObject(raw);
                    if (JourneyMath.optLong(old, "startMs", 0L) == startMs) {
                        journal(c).edit().remove(KEY_PENDING_PRICE).apply();
                    }
                } catch (Throwable ignored) {
                }
            }
            return true;
        }
        JSONObject pending = new JSONObject();
        try {
            pending.put("startMs", startMs);
            pending.put("price", value);
        } catch (Throwable t) {
            LogStore.add(c, "journey: pending price save failed: " + t);
            return false;
        }
        journal(c).edit().putString(KEY_PENDING_PRICE, pending.toString()).apply();
        return true;
    }

    /** Цена закрытой зарядки (BYN за кВт·ч); null — удалить цену. */
    public static synchronized boolean setChargePrice(Context c, long startMs, Double price) {
        if (startMs <= 0L) return false;
        return updateChargePrice(c, startMs, price);
    }

    private static double normalizeChargePrice(Double price) {
        if (price == null || !Double.isFinite(price)) return 0.0;
        double v = Math.max(0.0, Math.min(JourneyMath.MAX_PRICE, price));
        v = JourneyMath.round(v, 2);
        return v > 0.0 ? v : 0.0;
    }

    private static boolean updateChargePrice(Context c, long startMs, Double price) {
        JSONArray arr = charges(c);
        boolean changed = false;
        double value = normalizeChargePrice(price);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            if (JourneyMath.optLong(item, "startMs", 0L) != startMs) continue;
            try {
                if (value > 0.0) item.put("pricePerKwh", value);
                else item.remove("pricePerKwh");
                item.remove("paid");
                changed = true;
            } catch (Throwable t) {
                LogStore.add(c, "journey: setChargePrice failed: " + t);
                return false;
            }
            break;
        }
        if (!changed) return false;
        SharedPreferences.Editor ed = journal(c).edit().putString("charges", arr.toString());
        JSONObject first = arr.optJSONObject(0);
        if (first != null) ed.putString("last_charge", first.toString());
        String pendingRaw = journal(c).getString(KEY_PENDING_PRICE, "");
        if (pendingRaw != null && !pendingRaw.isEmpty()) {
            try {
                JSONObject pending = new JSONObject(pendingRaw);
                if (JourneyMath.optLong(pending, "startMs", 0L) == startMs) {
                    ed.remove(KEY_PENDING_PRICE);
                }
            } catch (Throwable ignored) {
            }
        }
        ed.apply();
        notifyPhone(c);
        return true;
    }

    public static synchronized boolean removeCharge(Context c, long startMs) {
        JSONArray arr = charges(c);
        JSONArray out = new JSONArray();
        boolean removed = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            if (JourneyMath.optLong(item, "startMs", 0L) == startMs) {
                removed = true;
                continue;
            }
            out.put(item);
        }
        if (!removed) return false;
        SharedPreferences.Editor ed = journal(c).edit().putString("charges", out.toString());
        if (out.length() == 0) ed.remove("last_charge");
        ed.apply();
        notifyPhone(c);
        return true;
    }

    public static synchronized void clearTrips(Context c) {
        journal(c).edit().putString("trips", "[]").apply();
        TrackStorage.deleteAll(c);
        notifyPhone(c);
    }

    public static synchronized void clearCharges(Context c) {
        journal(c).edit().putString("charges", "[]").remove("last_charge").apply();
        notifyPhone(c);
    }

    private static void notifyPhone(Context c) {
        try {
            com.ex2tools.iv.phone.PhoneMirrorService.pushJournal(c);
        } catch (Throwable ignored) {
        }
    }

    /** "nowMs;soc;odo"; NaN сохраняется как "NaN". */
    public static String lastSeenRaw(Context c) {
        return journal(c).getString("last_seen", "");
    }

    public static void saveLastSeen(Context c, long nowMs, double soc, double odo) {
        String s = String.format(Locale.US, "%d;%s;%s", nowMs,
                Double.isFinite(soc) ? String.valueOf(soc) : "NaN",
                Double.isFinite(odo) ? String.valueOf(odo) : "NaN");
        journal(c).edit().putString("last_seen", s).apply();
    }
}
