package com.ex2tools.phone;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Чистая математика и форматирование раздела «Поездки» (без Android). */
public final class JournalMath {

    public static final double BATTERY_KWH = 39.4;
    /** Максимальная цена за кВт·ч в BYN. */
    public static final double MAX_PRICE = 1000.0;

    private JournalMath() {
    }

    public static double round(double value, int digits) {
        if (!Double.isFinite(value)) return value;
        double p = Math.pow(10, digits);
        return Math.round(value * p) / p;
    }

    public static double optDouble(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return Double.NaN;
        double v = o.optDouble(key, Double.NaN);
        return Double.isFinite(v) ? v : Double.NaN;
    }

    public static Integer optIntOrNull(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        double v = o.optDouble(key, Double.NaN);
        return Double.isFinite(v) ? (int) Math.round(v) : null;
    }

    public static Integer optInt(JSONObject o, String key) {
        if (o == null || !o.has(key) || o.isNull(key)) return null;
        return o.optInt(key);
    }

    public static long optLong(JSONObject o, String key, long def) {
        if (o == null || !o.has(key) || o.isNull(key)) return def;
        return o.optLong(key, def);
    }

    /** Израсходованная энергия поездки, кВт·ч (NaN если неизвестна). */
    public static double used(JSONObject trip) {
        return optDouble(trip, "kwh");
    }

    /** Добавленная энергия зарядной сессии, кВт·ч. */
    public static double added(JSONObject charge) {
        double v = optDouble(charge, "addedKwh");
        return Double.isFinite(v) ? v : 0.0;
    }

    /** Своя цена зарядки за кВт·ч: pricePerKwh или выведенная из старой суммы paid. */
    public static double ownChargePrice(JSONObject charge) {
        if (charge == null) return Double.NaN;
        double explicit = optDouble(charge, "pricePerKwh");
        if (Double.isFinite(explicit) && explicit > 0.0) return explicit;
        double paid = optDouble(charge, "paid");
        if (Double.isFinite(paid) && paid >= 0.0) {
            double added = added(charge);
            if (added > 0.0) return paid / added;
        }
        return Double.NaN;
    }

    /** Действующая цена зарядки за кВт·ч: своя, иначе тариф по умолчанию. */
    public static double chargePrice(JSONObject charge, double fallbackPrice) {
        if (charge == null) return Double.NaN;
        double explicit = optDouble(charge, "pricePerKwh");
        if (Double.isFinite(explicit) && explicit > 0.0) return explicit;
        double paid = optDouble(charge, "paid");
        if (Double.isFinite(paid) && paid >= 0.0) {
            double added = added(charge);
            return added > 0.0 ? paid / added : Double.NaN;
        }
        if (Double.isFinite(fallbackPrice) && fallbackPrice > 0.0) return fallbackPrice;
        return Double.NaN;
    }

    /**
     * Стоимость зарядки: явная цена × добавленные кВт·ч, иначе старая сумма paid,
     * иначе тариф по умолчанию. Зарядка с ценой считается строго по цене.
     */
    public static double chargeCost(JSONObject charge, double fallbackPrice) {
        if (charge == null) return Double.NaN;
        double added = added(charge);
        double explicit = optDouble(charge, "pricePerKwh");
        if (Double.isFinite(explicit) && explicit > 0.0 && added > 0.0) {
            return added * explicit;
        }
        double paid = optDouble(charge, "paid");
        if (Double.isFinite(paid) && paid >= 0.0) return paid;
        if (added > 0.0 && Double.isFinite(fallbackPrice) && fallbackPrice > 0.0) {
            return added * fallbackPrice;
        }
        return Double.NaN;
    }

    /** Итог расчёта стоимости поездки по средней цене энергии в батарее. */
    public static final class TripCost {
        public double cost = Double.NaN;
        public double price = Double.NaN;
    }

    private static final class EnergyEvent {
        long at;
        long start;
        int type; // 0 — зарядка, 1 — поездка
        double kwh;
        double price;
    }

    /**
     * Считает стоимость поездок по средневзвешенной цене энергии в батарее:
     * каждая зарядка добавляет кВт·ч по своей цене (или тарифу по умолчанию),
     * каждая поездка расходует кВт·ч по текущей средней цене. Так дорогая
     * быстрая дозарядка в полупустую батарею не удорожает все поездки целиком,
     * а при полной зарядке цена сразу становится ценой этой зарядки.
     * Результат: Map от startMs поездки к TripCost.
     */
    public static Map<Long, TripCost> tripCosts(JSONArray trips, JSONArray charges,
                                                double defaultPrice) {
        Map<Long, TripCost> out = new HashMap<>();
        if (trips == null || trips.length() == 0) return out;
        double fallback = Double.isFinite(defaultPrice) && defaultPrice > 0.0
                ? defaultPrice : Double.NaN;
        List<EnergyEvent> events = new ArrayList<>();
        long firstStart = Long.MAX_VALUE;
        double firstSoc = Double.NaN;
        double firstOwnPrice = Double.NaN;
        long firstOwnStart = Long.MAX_VALUE;

        if (charges != null) {
            for (int i = 0; i < charges.length(); i++) {
                JSONObject ch = charges.optJSONObject(i);
                if (ch == null) continue;
                long start = optLong(ch, "startMs", 0L);
                if (start <= 0L) continue;
                long end = optLong(ch, "endMs", 0L);
                long at = end > start ? end : start;
                double own = ownChargePrice(ch);
                if (Double.isFinite(own) && start < firstOwnStart) {
                    firstOwnStart = start;
                    firstOwnPrice = own;
                }
                double added = added(ch);
                if (!(added > 0.0)) continue;
                EnergyEvent e = new EnergyEvent();
                e.at = at;
                e.start = start;
                e.type = 0;
                e.kwh = added;
                e.price = own;
                events.add(e);
                if (start < firstStart) {
                    firstStart = start;
                    firstSoc = optDouble(ch, "socStart");
                }
            }
        }
        for (int i = 0; i < trips.length(); i++) {
            JSONObject tr = trips.optJSONObject(i);
            if (tr == null) continue;
            long start = optLong(tr, "startMs", 0L);
            if (start <= 0L) continue;
            out.put(start, new TripCost());
            long end = optLong(tr, "endMs", start);
            long at = end > start ? end : start;
            double usedKwh = used(tr);
            if (!(usedKwh > 0.0)) continue;
            EnergyEvent e = new EnergyEvent();
            e.at = at;
            e.start = start;
            e.type = 1;
            e.kwh = usedKwh;
            events.add(e);
            if (start < firstStart) {
                firstStart = start;
                firstSoc = optDouble(tr, "socStart");
            }
        }
        if (events.isEmpty()) return out;

        double basePrice = Double.isFinite(fallback) ? fallback : firstOwnPrice;
        double energy = 0.0;
        double value = 0.0;
        double avgPrice = Double.NaN;
        if (Double.isFinite(basePrice) && basePrice > 0.0
                && Double.isFinite(firstSoc) && firstSoc > 0.0) {
            double soc = Math.max(0.0, Math.min(100.0, firstSoc));
            energy = soc / 100.0 * BATTERY_KWH;
            value = energy * basePrice;
            avgPrice = basePrice;
        }

        Collections.sort(events, (a, b) -> {
            int byTime = Long.compare(a.at, b.at);
            if (byTime != 0) return byTime;
            int byType = Integer.compare(a.type, b.type);
            if (byType != 0) return byType;
            return Long.compare(a.start, b.start);
        });

        for (EnergyEvent e : events) {
            if (e.type == 0) {
                double p = Double.isFinite(e.price) ? e.price : fallback;
                if (Double.isFinite(p) && p > 0.0 && e.kwh > 0.0) {
                    energy += e.kwh;
                    value += e.kwh * p;
                    avgPrice = value / energy;
                }
                continue;
            }
            TripCost tc = out.get(e.start);
            if (tc == null) {
                tc = new TripCost();
                out.put(e.start, tc);
            }
            double avg = energy > 0.0 ? value / energy : avgPrice;
            if (!Double.isFinite(avg)) avg = fallback;
            if (!Double.isFinite(avg) || avg <= 0.0) continue;
            tc.cost = e.kwh * avg;
            tc.price = avg;
            double take = Math.min(energy, e.kwh);
            if (take > 0.0) {
                energy -= take;
                value -= take * avg;
                if (energy <= 1e-9) {
                    energy = 0.0;
                    value = 0.0;
                }
            }
            avgPrice = avg;
        }
        return out;
    }

    public static final class MonthSummary {
        public int monthNumber;
        public int trips;
        public double km;
        public long ms;
        public double energy;
        public double kmKnown;
        public double per100 = Double.NaN;
        public double costPer100 = Double.NaN;
        public double cost;
        public boolean energyEstimated;
        public int charges;
        public double addedKwh;
        public double pricedAddedKwh;
        public double chargeCost;
        public int unpriced;
        public long chargeMs;
        public double chargePeakKw = Double.NaN;
        public double chargeAvgKw = Double.NaN;
        public boolean chargeEstimated;
    }

    /** Начало и конец (не включая) календарного месяца со сдвигом ago назад. */
    public static long[] monthRange(long nowMs, int ago) {
        Calendar cal = Calendar.getInstance(TimeZone.getDefault());
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.DAY_OF_MONTH, 1);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        cal.add(Calendar.MONTH, -ago);
        long from = cal.getTimeInMillis();
        cal.add(Calendar.MONTH, 1);
        return new long[]{from, cal.getTimeInMillis()};
    }

    public static boolean inMonth(long timeMs, long nowMs, int ago) {
        long[] r = monthRange(nowMs, ago);
        return timeMs >= r[0] && timeMs < r[1];
    }

    public static MonthSummary month(JSONArray trips, JSONArray charges, double price,
                                     long nowMs, int ago) {
        MonthSummary s = new MonthSummary();
        long[] range = monthRange(nowMs, ago);
        long from = range[0];
        long to = range[1];
        Calendar cal = Calendar.getInstance(TimeZone.getDefault());
        cal.setTimeInMillis(from);
        s.monthNumber = cal.get(Calendar.MONTH) + 1;

        int pricedTrips = 0;
        if (trips != null) {
            Map<Long, TripCost> costs = tripCosts(trips, charges, price);
            for (int i = 0; i < trips.length(); i++) {
                JSONObject t = trips.optJSONObject(i);
                if (t == null) continue;
                long start = optLong(t, "startMs", 0L);
                if (start < from || start >= to) continue;
                s.trips++;
                double km = optDouble(t, "km");
                if (Double.isFinite(km)) s.km += km;
                long end = optLong(t, "endMs", start);
                s.ms += Math.max(0L, end - start);
                double used = used(t);
                if (Double.isFinite(used) && Double.isFinite(km) && km >= 1.0) {
                    s.energy += used;
                    s.kmKnown += km;
                    if (t.optBoolean("estimated", false)) s.energyEstimated = true;
                }
                TripCost tc = costs.get(start);
                if (tc != null && Double.isFinite(tc.cost)) {
                    s.cost += tc.cost;
                    pricedTrips++;
                }
            }
        }
        if (pricedTrips == 0) s.cost = Double.NaN;
        if (s.kmKnown >= 5.0 && s.energy > 0.0) {
            s.per100 = s.energy / s.kmKnown * 100.0;
            if (pricedTrips > 0) s.costPer100 = s.cost / s.kmKnown * 100.0;
        }
        int pricedCharges = 0;
        if (charges != null) {
            for (int i = 0; i < charges.length(); i++) {
                JSONObject c = charges.optJSONObject(i);
                if (c == null) continue;
                long start = optLong(c, "startMs", 0L);
                if (start < from || start >= to) continue;
                s.charges++;
                double addedKwh = added(c);
                s.addedKwh += addedKwh;
                long end = optLong(c, "endMs", 0L);
                if (end > start) s.chargeMs += end - start;
                if (c.optBoolean("estimated", false)) s.chargeEstimated = true;
                double peak = optDouble(c, "peakKw");
                if (Double.isFinite(peak) && (!Double.isFinite(s.chargePeakKw)
                        || peak > s.chargePeakKw)) {
                    s.chargePeakKw = peak;
                }
                double cost = chargeCost(c, price);
                if (Double.isNaN(cost)) s.unpriced++;
                else {
                    s.chargeCost += cost;
                    s.pricedAddedKwh += addedKwh;
                    pricedCharges++;
                }
            }
        }
        if (pricedCharges == 0) s.chargeCost = Double.NaN;
        if (s.chargeMs > 0 && s.addedKwh > 0) {
            s.chargeAvgKw = s.addedKwh / (s.chargeMs / 3_600_000.0);
        }
        return s;
    }

    /** Денежная сумма в BYN в русской записи: «1 234,56 BYN». */
    private static DecimalFormat decimalFormat(String pattern) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.US);
        symbols.setDecimalSeparator(',');
        symbols.setGroupingSeparator(' ');
        return new DecimalFormat(pattern, symbols);
    }

    /** Число без единицы измерения: 2 знака, русская запятая и пробелы в разрядах. */
    public static String moneyValue(double value) {
        if (!Double.isFinite(value)) return "—";
        return decimalFormat("#,##0.00").format(value);
    }

    /** Сумма в BYN: «1 234,56 BYN». */
    public static String money(double value) {
        if (!Double.isFinite(value)) return "—";
        return moneyValue(value) + " BYN";
    }

    /** Фиксированное число знаков после запятой с запятой: 23,1. */
    public static String decimal(double value, int digits) {
        if (!Double.isFinite(value)) return "—";
        String text = String.format(Locale.US, "%." + digits + "f", value);
        return text.replace('.', ',');
    }

    /** Число для поля ввода суммы/цены: без группировки разрядов, два знака. */
    public static String amount(double value) {
        if (!Double.isFinite(value)) return "";
        return String.format(Locale.US, "%.2f", value);
    }

    public static String number(double value) {
        if (!Double.isFinite(value)) return "—";
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return decimalFormat("#,##0").format(value);
        }
        return decimalFormat("#,##0.0").format(value);
    }

    /** Длительность зарядки с десятыми минуты: «29,5 мин» / «1 ч 05 мин». */
    public static String chargeDuration(long ms) {
        if (ms <= 0) return "—";
        if (ms < 3_600_000L) {
            return decimal(ms / 60_000.0, 1) + " мин";
        }
        long minutes = Math.round(ms / 60_000.0);
        return (minutes / 60) + " ч " + String.format(Locale.US, "%02d", minutes % 60) + " мин";
    }

    public static String duration(long ms) {
        long minutes = Math.max(1L, Math.round(ms / 60000.0));
        if (minutes >= 60) return (minutes / 60) + " ч " + String.format(Locale.US, "%02d", minutes % 60) + " мин";
        return minutes + " мин";
    }

    private static SimpleDateFormat fmt(String pattern, TimeZone tz) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(tz);
        return f;
    }

    public static String day(long ms, long nowMs, TimeZone tz) {
        Calendar a = Calendar.getInstance(tz);
        Calendar b = Calendar.getInstance(tz);
        a.setTimeInMillis(ms);
        b.setTimeInMillis(nowMs);
        int sameYear = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) ? 1 : 0;
        if (sameYear == 1 && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return "Сегодня";
        b.add(Calendar.DAY_OF_YEAR, -1);
        if (sameYear == 1 && a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)) return "Вчера";
        return a.get(Calendar.YEAR) == Calendar.getInstance(tz).get(Calendar.YEAR)
                ? fmt("dd.MM", tz).format(new Date(ms)) : fmt("dd.MM.yyyy", tz).format(new Date(ms));
    }

    public static String clock(long ms, TimeZone tz) {
        return fmt("HH:mm", tz).format(new Date(ms));
    }
}
