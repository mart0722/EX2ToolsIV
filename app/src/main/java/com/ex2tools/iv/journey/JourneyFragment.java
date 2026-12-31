package com.ex2tools.iv.journey;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymeDialog;
import com.ex2tools.iv.ui.FlymeDialogBuilder;
import com.ex2tools.iv.ui.FlymePress;
import com.ex2tools.iv.ui.FlymeSegmentedGroup;
import com.ex2tools.iv.ui.FlymeSwitchRow;
import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/** Раздел «Поездки»: история поездок, зарядки и настройки учёта. */
public final class JourneyFragment extends Fragment implements com.ex2tools.iv.ui.SearchNavigable {

    private static final int REQ_LOCATION = 71;

    private static final int TRIP_FILTER_ALL = 0;
    private static final int TRIP_FILTER_ROUTE = 1;
    private static final int TRIP_FILTER_NO_ROUTE = 2;
    private static final int TRIP_FILTER_DISTANCE = 3;
    private static final int TRIP_FILTER_ENERGY = 4;

    private static final int CHARGE_FILTER_ALL = 0;
    private static final int CHARGE_FILTER_PRICED = 1;
    private static final int CHARGE_FILTER_UNPRICED = 2;

    private FlymeSegmentedGroup tabs;
    private FlymeSegmentedGroup monthGroup;
    private View panelTrips;
    private View panelCharges;
    private View panelSettings;

    private TextView tripLive;
    private TextView chargeLive;
    private MaterialButton chargeLivePrice;

    private TextView tripKpiKmValue;
    private TextView tripKpiUseValue;
    private TextView tripKpiCostValue;
    private TextView tripKpiCostUnit;
    private TextView tripKpiTimeValue;
    private TextView chargeKpiSessionsValue;
    private TextView chargeKpiSessionsUnit;
    private TextView chargeKpiAddedValue;
    private TextView chargeKpiAddedUnit;
    private TextView chargeKpiCostValue;
    private TextView chargeKpiCostUnit;
    private TextView chargeKpiPowerValue;
    private TextView chargeKpiPowerUnit;

    private TextView tripListCount;
    private TextView chargeListCount;
    private LinearLayout tripList;
    private LinearLayout chargeList;
    private FlymeSwitchRow recordSwitch;
    private FlymeSwitchRow routesSwitch;
    private TextView priceRow;
    private MaterialButton tripFilter;
    private MaterialButton chargeFilter;
    private MaterialButton tripClear;
    private MaterialButton chargeClear;

    private int selectedTab;
    private int monthAgo;
    private int tripFilterMode = TRIP_FILTER_ALL;
    private int chargeFilterMode = CHARGE_FILTER_ALL;
    private boolean binding;
    private String lastRenderSig;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!isAdded()) return;
            refresh();
            handler.postDelayed(this, 2000L);
        }
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (sp, key) -> handler.post(() -> {
                if (isAdded()) refresh();
            });

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_journey, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Context c = requireContext();
        tabs = view.findViewById(R.id.journeyTabs);
        monthGroup = view.findViewById(R.id.journeyMonthGroup);
        panelTrips = view.findViewById(R.id.journeyPanelTrips);
        panelCharges = view.findViewById(R.id.journeyPanelCharges);
        panelSettings = view.findViewById(R.id.journeyPanelSettings);
        tripLive = view.findViewById(R.id.tripLive);
        chargeLive = view.findViewById(R.id.chargeLive);
        chargeLivePrice = view.findViewById(R.id.chargeLivePrice);
        chargeLivePrice.setOnClickListener(v -> {
            JourneyService.LiveCharge live = JourneyService.liveCharge();
            if (live != null) showLiveChargePriceDialog(live);
            else refresh();
        });

        tripKpiKmValue = view.findViewById(R.id.tripKpiKmValue);
        tripKpiUseValue = view.findViewById(R.id.tripKpiUseValue);
        tripKpiCostValue = view.findViewById(R.id.tripKpiCostValue);
        tripKpiCostUnit = view.findViewById(R.id.tripKpiCostUnit);
        tripKpiTimeValue = view.findViewById(R.id.tripKpiTimeValue);
        chargeKpiSessionsValue = view.findViewById(R.id.chargeKpiSessionsValue);
        chargeKpiSessionsUnit = view.findViewById(R.id.chargeKpiSessionsUnit);
        chargeKpiAddedValue = view.findViewById(R.id.chargeKpiAddedValue);
        chargeKpiAddedUnit = view.findViewById(R.id.chargeKpiAddedUnit);
        chargeKpiCostValue = view.findViewById(R.id.chargeKpiCostValue);
        chargeKpiCostUnit = view.findViewById(R.id.chargeKpiCostUnit);
        chargeKpiPowerValue = view.findViewById(R.id.chargeKpiPowerValue);
        chargeKpiPowerUnit = view.findViewById(R.id.chargeKpiPowerUnit);

        tripListCount = view.findViewById(R.id.tripListCount);
        chargeListCount = view.findViewById(R.id.chargeListCount);
        tripList = view.findViewById(R.id.tripList);
        chargeList = view.findViewById(R.id.chargeList);
        recordSwitch = view.findViewById(R.id.journeyRecord);
        routesSwitch = view.findViewById(R.id.journeyRoutes);
        priceRow = view.findViewById(R.id.journeyPriceRow);
        tripFilter = view.findViewById(R.id.tripFilter);
        chargeFilter = view.findViewById(R.id.chargeFilter);
        tripClear = view.findViewById(R.id.tripClear);
        chargeClear = view.findViewById(R.id.chargeClear);

        binding = true;
        tabs.check(R.id.journeyTabTrips);
        monthGroup.check(R.id.journeyMonthNow);
        binding = false;
        applyTab();

        tabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            selectedTab = checkedId == R.id.journeyTabCharges ? 1
                    : checkedId == R.id.journeyTabSettings ? 2 : 0;
            applyTab();
            refresh();
        });
        monthGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            monthAgo = checkedId == R.id.journeyMonthPrev ? 1 : 0;
            refresh();
        });

        recordSwitch.setChecked(TripStore.record(c));
        recordSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            TripStore.setRecord(requireContext(), checked);
            JourneyService.sync(requireContext());
            if (checked && TripStore.saveRoutes(requireContext()) && !hasLocation(requireContext())) {
                requestLocationPermission();
            }
            refresh();
        });
        routesSwitch.setChecked(TripStore.saveRoutes(c));
        routesSwitch.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            TripStore.setSaveRoutes(requireContext(), checked);
            if (checked && !hasLocation(requireContext())) requestLocationPermission();
            refresh();
        });
        FlymePress.bind(priceRow);
        priceRow.setOnClickListener(v -> showPriceDialog());
        FlymePress.bind(tripClear);
        tripClear.setOnClickListener(v -> confirmClearTrips());
        FlymePress.bind(chargeClear);
        chargeClear.setOnClickListener(v -> confirmClearCharges());
        tripFilter.setOnClickListener(v -> showTripFilter());
        chargeFilter.setOnClickListener(v -> showChargeFilter());

        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        Context c = requireContext();
        c.getSharedPreferences("journey", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(prefListener);
        c.getSharedPreferences("vehicle_journal", Context.MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(prefListener);
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    public void onPause() {
        handler.removeCallbacks(tick);
        Context c = requireContext();
        c.getSharedPreferences("journey", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(prefListener);
        c.getSharedPreferences("vehicle_journal", Context.MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(prefListener);
        super.onPause();
    }

    @Override
    public void openSearchTarget(String target) {
        if (tabs == null) return;
        int tab = "charges".equals(target) ? 1 : ("settings".equals(target) ? 2 : 0);
        selectedTab = tab;
        tabs.check(tab == 1 ? R.id.journeyTabCharges
                : (tab == 2 ? R.id.journeyTabSettings : R.id.journeyTabTrips));
        applyTab();
        refresh();
    }

    private void applyTab() {
        if (getActivity() instanceof MainActivity activity) {
            activity.onSettingsTabChanged(this, selectedTab);
        }
        if (panelTrips == null) return;
        panelTrips.setVisibility(selectedTab == 0 ? View.VISIBLE : View.GONE);
        panelCharges.setVisibility(selectedTab == 1 ? View.VISIBLE : View.GONE);
        panelSettings.setVisibility(selectedTab == 2 ? View.VISIBLE : View.GONE);
        if (monthGroup != null) {
            monthGroup.setVisibility(selectedTab == 2 ? View.GONE : View.VISIBLE);
        }
    }

    private void refresh() {
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        recordSwitch.setChecked(TripStore.record(c));
        routesSwitch.setChecked(TripStore.saveRoutes(c));
        binding = false;
        double price = TripStore.price(c);
        priceRow.setText(price > 0
                ? getString(R.string.journey_price_fmt, JourneyMath.money(price))
                : getString(R.string.journey_price_not_set));
        updateLiveTrip(c);
        updateLiveCharge(c);
        SharedPreferences journal = c.getSharedPreferences("vehicle_journal", Context.MODE_PRIVATE);
        String sig = price + "|" + monthAgo + "|" + tripFilterMode + "|" + chargeFilterMode
                + "|" + journal.getString("trips", "") + "|" + journal.getString("charges", "");
        if (!sig.equals(lastRenderSig)) {
            lastRenderSig = sig;
            renderTrips();
            renderCharges();
        }
    }

    // ------------------------------------------------------------------ live

    /** Live-сводка текущей зарядной сессии: заряд, мощность, добавлено кВт·ч, ETA. */
    private void updateLiveCharge(Context c) {
        if (chargeLive == null) return;
        JourneyService.LiveCharge live = JourneyService.liveCharge();
        if (live == null) {
            chargeLive.setVisibility(View.GONE);
            if (chargeLivePrice != null) chargeLivePrice.setVisibility(View.GONE);
            return;
        }
        double price = TripStore.pendingChargePrice(c, live.startMs);
        long now = System.currentTimeMillis();
        long elapsed = Math.max(0L, now - live.startMs);
        String socNow = Double.isFinite(live.socNow) ? JourneyMath.number(live.socNow) : "-";
        String socStart = Double.isFinite(live.socStart) ? JourneyMath.number(live.socStart) : "-";
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.journey_live_charge_title));
        if (Double.isFinite(live.socStart)) {
            sb.append('\n').append(getString(R.string.journey_charge_live_line1,
                    socStart, socNow, live.targetPercent));
        } else {
            sb.append('\n').append(getString(R.string.journey_charge_live_line1_simple,
                    socNow, live.targetPercent));
        }
        String est = live.estimated ? getString(R.string.journey_est) : "";
        String power = Double.isFinite(live.powerKw) ? JourneyMath.number(live.powerKw) : "-";
        String peak = Double.isFinite(live.peakKw) ? JourneyMath.number(live.peakKw) : "-";
        sb.append('\n').append(getString(R.string.journey_charge_live_line2,
                JourneyMath.number(live.addedKwh), est, power, peak));
        String eta = "";
        if (Double.isFinite(live.socNow) && Double.isFinite(live.powerKw)
                && live.powerKw >= 0.5 && live.socNow < live.targetPercent) {
            double remainingKwh = (live.targetPercent - live.socNow) / 100.0
                    * JourneyMath.BATTERY_KWH;
            long mins = Math.max(1L, Math.round(remainingKwh / live.powerKw * 60.0));
            eta = getString(R.string.journey_charge_live_eta, mins);
        }
        sb.append('\n').append(getString(R.string.journey_charge_live_line3,
                JourneyMath.duration(elapsed), eta));
        if (Double.isFinite(price) && price > 0.0) {
            double cost = live.addedKwh * price;
            String costText = (live.estimated ? "≈ " : "") + JourneyMath.money(cost);
            sb.append('\n').append(getString(R.string.journey_charge_live_price,
                    JourneyMath.money(price), costText));
        }
        if (live.stoppedSince > 0L) {
            long leftMs = live.stoppedSince + TripRecorder.CHARGE_END_HOLD_MS - now;
            if (leftMs > 0L) {
                sb.append('\n').append(getString(R.string.journey_charge_live_stopping,
                        (leftMs + 999L) / 1000L));
            } else {
                sb.append('\n').append(getString(R.string.journey_charge_live_finishing));
            }
        }
        chargeLive.setText(sb.toString());
        chargeLive.setVisibility(View.VISIBLE);
        if (chargeLivePrice != null) {
            chargeLivePrice.setText(Double.isFinite(price) && price > 0.0
                    ? R.string.journey_charge_price_btn_edit
                    : R.string.journey_charge_price_btn);
            chargeLivePrice.setVisibility(View.VISIBLE);
        }
    }

    /** Live-сводка текущей поездки: путь, время, скорость, время до конца записи. */
    private void updateLiveTrip(Context c) {
        if (tripLive == null) return;
        JourneyService.LiveTrip live = JourneyService.liveTrip();
        if (live == null) {
            tripLive.setVisibility(View.GONE);
            return;
        }
        long now = System.currentTimeMillis();
        long elapsed = Math.max(0L, now - live.startMs);
        double hours = elapsed / 3_600_000.0;
        int avg = hours >= 0.002 ? (int) Math.round(live.km / hours) : 0;
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.journey_live_title));
        sb.append('\n').append(getString(R.string.journey_live_line1,
                JourneyMath.number(live.km), JourneyMath.duration(elapsed)));
        sb.append('\n').append(getString(R.string.journey_live_line2, avg, live.maxKmh));
        if (live.parkedSince > 0L) {
            long leftMs = live.parkedSince + TripRecorder.PARKED_ENDS_TRIP_MS - now;
            if (leftMs > 0L) {
                long leftSec = (leftMs + 999L) / 1000L;
                sb.append('\n').append(getString(R.string.journey_live_stopping, leftSec));
            } else {
                sb.append('\n').append(getString(R.string.journey_live_finishing));
            }
        }
        tripLive.setText(sb.toString());
        tripLive.setVisibility(View.VISIBLE);
    }

    // --------------------------------------------------------------- trips

    private void renderTrips() {
        if (!isAdded() || tripList == null) return;
        Context c = requireContext();
        JSONArray tripsAll = TripStore.trips(c);
        JSONArray chargesAll = TripStore.charges(c);
        double price = TripStore.price(c);
        long now = System.currentTimeMillis();
        Map<Long, JourneyMath.TripCost> costMap =
                JourneyMath.tripCosts(tripsAll, chargesAll, price);
        JourneyMath.MonthSummary s = JourneyMath.month(tripsAll, chargesAll, price, now, monthAgo);

        renderTripKpi(c, s, price);

        tripList.removeAllViews();
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < tripsAll.length(); i++) {
            JSONObject t = tripsAll.optJSONObject(i);
            if (t == null) continue;
            long start = JourneyMath.optLong(t, "startMs", 0L);
            if (!JourneyMath.inMonth(start, now, monthAgo)) continue;
            if (!tripMatchesFilter(t)) continue;
            items.add(t);
        }
        DailyChart chart = panelTrips.findViewById(R.id.tripChart);
        chart.showMonth(items, now, monthAgo, false);
        int total = items.size();
        tripListCount.setText(total + " " + tripsWord(total));
        if (items.isEmpty()) {
            boolean anyInMonth = false;
            for (int i = 0; i < tripsAll.length(); i++) {
                JSONObject t = tripsAll.optJSONObject(i);
                if (t != null && JourneyMath.inMonth(
                        JourneyMath.optLong(t, "startMs", 0L), now, monthAgo)) {
                    anyInMonth = true;
                    break;
                }
            }
            String text = tripsAll.length() == 0
                    ? getString(TripStore.record(c)
                    ? R.string.journey_no_trips_recording
                    : R.string.journey_no_trips)
                    : anyInMonth ? getString(R.string.journey_no_trips_filter)
                    : getString(R.string.journey_no_trips_month);
            tripList.addView(emptyView(c, text));
            return;
        }
        sortTrips(items);
        TimeZone tz = TimeZone.getDefault();
        boolean sortedByValue = tripFilterMode == TRIP_FILTER_DISTANCE
                || tripFilterMode == TRIP_FILTER_ENERGY;
        if (sortedByValue) {
            for (JSONObject t : items) {
                tripList.addView(tripCard(c, t,
                        costMap.get(JourneyMath.optLong(t, "startMs", 0L)), now, tz));
            }
        } else {
            int i = 0;
            while (i < items.size()) {
                long dayStart = JourneyMath.optLong(items.get(i), "startMs", 0L);
                String day = JourneyMath.day(dayStart, now, tz);
                int j = i;
                double dayKm = 0.0;
                while (j < items.size()
                        && day.equals(JourneyMath.day(JourneyMath.optLong(
                        items.get(j), "startMs", 0L), now, tz))) {
                    double km = JourneyMath.optDouble(items.get(j), "km");
                    if (Double.isFinite(km)) dayKm += km;
                    j++;
                }
                tripList.addView(groupHeader(c, getString(R.string.journey_day_trips,
                        day, j - i, tripsWord(j - i),
                        JourneyMath.decimal(dayKm, 1)), i == 0));
                for (int k = i; k < j; k++) {
                    JSONObject item = items.get(k);
                    tripList.addView(tripCard(c, item,
                            costMap.get(JourneyMath.optLong(item, "startMs", 0L)), now, tz));
                }
                i = j;
            }
        }
    }

    private void renderTripKpi(Context c, JourneyMath.MonthSummary s, double price) {
        tripKpiKmValue.setText(s.trips > 0 ? JourneyMath.decimal(s.km, 1) : "—");
        if (Double.isFinite(s.per100)) {
            tripKpiUseValue.setText((s.energyEstimated ? "≈ " : "") + JourneyMath.decimal(s.per100, 1));
        } else {
            tripKpiUseValue.setText("—");
        }
        if (Double.isFinite(s.cost)) {
            tripKpiCostValue.setText(JourneyMath.moneyValue(s.cost));
            tripKpiCostUnit.setText("BYN · " + getString(R.string.journey_kpi_cost_sub,
                    s.trips, tripsWord(s.trips)));
        } else {
            tripKpiCostValue.setText("—");
            tripKpiCostUnit.setText(price > 0
                    ? getString(R.string.journey_kpi_cost_sub, s.trips, tripsWord(s.trips))
                    : getString(R.string.journey_kpi_price_none));
        }
        long minutes = s.ms > 0 ? Math.max(1L, Math.round(s.ms / 60_000.0)) : 0L;
        tripKpiTimeValue.setText(minutes > 0 ? String.valueOf(minutes) : "—");
    }

    private boolean tripMatchesFilter(JSONObject t) {
        switch (tripFilterMode) {
            case TRIP_FILTER_ROUTE:
                return t.optBoolean("route", false);
            case TRIP_FILTER_NO_ROUTE:
                return !t.optBoolean("route", false);
            default:
                return true;
        }
    }

    private void sortTrips(List<JSONObject> items) {
        if (tripFilterMode == TRIP_FILTER_DISTANCE) {
            Collections.sort(items, (a, b) -> Double.compare(
                    JourneyMath.optDouble(b, "km"), JourneyMath.optDouble(a, "km")));
            return;
        }
        if (tripFilterMode == TRIP_FILTER_ENERGY) {
            Collections.sort(items, (a, b) -> Double.compare(
                    JourneyMath.used(b), JourneyMath.used(a)));
            return;
        }
        Collections.sort(items, (a, b) -> Long.compare(
                JourneyMath.optLong(b, "startMs", 0L), JourneyMath.optLong(a, "startMs", 0L)));
    }

    private View tripCard(Context c, JSONObject t, JourneyMath.TripCost costInfo,
                          long now, TimeZone tz) {
        View card = LayoutInflater.from(c).inflate(R.layout.item_trip_card, tripList, false);
        long start = JourneyMath.optLong(t, "startMs", 0L);
        long end = JourneyMath.optLong(t, "endMs", start);
        double km = JourneyMath.optDouble(t, "km");
        double kwh = JourneyMath.used(t);
        double cost = costInfo != null ? costInfo.cost : Double.NaN;
        boolean estimated = t.optBoolean("estimated", false);
        boolean route = t.optBoolean("route", false);
        String title = getString(R.string.journey_trip_line1_short,
                JourneyMath.clock(start, tz), JourneyMath.clock(end, tz),
                JourneyMath.number(km));
        TextView titleView = card.findViewById(R.id.tripCardTitle);
        titleView.setText(title);
        StringBuilder meta = new StringBuilder();
        int avg = t.optInt("avgKmh", 0);
        int max = t.optInt("maxKmh", 0);
        if (avg > 0 || max > 0) {
            meta.append(getString(R.string.journey_trip_meta_speed, avg, max));
        }
        if (Double.isFinite(kwh)) {
            if (meta.length() > 0) meta.append(" · ");
            meta.append(estimated
                    ? getString(R.string.journey_kwh_est, JourneyMath.decimal(kwh, 1))
                    : getString(R.string.journey_kwh, JourneyMath.decimal(kwh, 1)));
        }
        if (Double.isFinite(cost)) {
            if (meta.length() > 0) meta.append(" · ");
            if (estimated) meta.append("≈ ");
            meta.append(JourneyMath.money(cost));
        }
        if (meta.length() == 0) meta.append("—");
        ((TextView) card.findViewById(R.id.tripCardMeta)).setText(meta.toString());
        card.findViewById(R.id.tripCardRoute).setVisibility(route ? View.VISIBLE : View.GONE);
        FlymePress.bind(card);
        card.setOnClickListener(v -> showTripDetail(t));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        card.setLayoutParams(lp);
        return card;
    }

    // -------------------------------------------------------------- charges

    private boolean chargeHasCost(JSONObject ch, double price) {
        return Double.isFinite(JourneyMath.chargeCost(ch, price));
    }

    private void renderCharges() {
        if (!isAdded() || chargeList == null) return;
        Context c = requireContext();
        JSONArray tripsAll = TripStore.trips(c);
        JSONArray chargesAll = TripStore.charges(c);
        double price = TripStore.price(c);
        long now = System.currentTimeMillis();
        JourneyMath.MonthSummary s = JourneyMath.month(tripsAll, chargesAll, price, now, monthAgo);

        renderChargeKpi(c, s, price);

        chargeList.removeAllViews();
        List<JSONObject> items = new ArrayList<>();
        for (int i = 0; i < chargesAll.length(); i++) {
            JSONObject ch = chargesAll.optJSONObject(i);
            if (ch == null) continue;
            long start = JourneyMath.optLong(ch, "startMs", 0L);
            if (!JourneyMath.inMonth(start, now, monthAgo)) continue;
            boolean hasCost = chargeHasCost(ch, price);
            if (chargeFilterMode == CHARGE_FILTER_PRICED && !hasCost) continue;
            if (chargeFilterMode == CHARGE_FILTER_UNPRICED && hasCost) continue;
            items.add(ch);
        }
        DailyChart chart = panelCharges.findViewById(R.id.chargeChart);
        chart.showMonth(items, now, monthAgo, true);
        int total = items.size();
        chargeListCount.setText(total + " " + chargesWord(total));
        if (items.isEmpty()) {
            boolean anyInMonth = false;
            for (int i = 0; i < chargesAll.length(); i++) {
                JSONObject ch = chargesAll.optJSONObject(i);
                if (ch != null && JourneyMath.inMonth(
                        JourneyMath.optLong(ch, "startMs", 0L), now, monthAgo)) {
                    anyInMonth = true;
                    break;
                }
            }
            String text = chargesAll.length() == 0 ? getString(R.string.journey_no_charges)
                    : anyInMonth ? getString(R.string.journey_no_charges_filter)
                    : getString(R.string.journey_no_charges_month);
            chargeList.addView(emptyView(c, text));
            return;
        }
        Collections.sort(items, (a, b) -> Long.compare(
                JourneyMath.optLong(b, "startMs", 0L), JourneyMath.optLong(a, "startMs", 0L)));
        TimeZone tz = TimeZone.getDefault();
        int i = 0;
        while (i < items.size()) {
            long dayStart = JourneyMath.optLong(items.get(i), "startMs", 0L);
            String day = JourneyMath.day(dayStart, now, tz);
            int j = i;
            double dayKwh = 0.0;
            while (j < items.size()
                    && day.equals(JourneyMath.day(JourneyMath.optLong(
                    items.get(j), "startMs", 0L), now, tz))) {
                dayKwh += JourneyMath.added(items.get(j));
                j++;
            }
            chargeList.addView(groupHeader(c, getString(R.string.journey_day_charges,
                    day, j - i, chargesWord(j - i), JourneyMath.decimal(dayKwh, 1)), i == 0));
            for (int k = i; k < j; k++) {
                chargeList.addView(chargeCard(c, items.get(k), price, tz));
            }
            i = j;
        }
    }

    private void renderChargeKpi(Context c, JourneyMath.MonthSummary s, double price) {
        if (s.charges > 0) {
            chargeKpiSessionsValue.setText(String.valueOf(s.charges));
            chargeKpiSessionsUnit.setText(s.chargeMs > 0
                    ? getString(R.string.journey_kpi_sessions_sub,
                    JourneyMath.chargeDuration(s.chargeMs))
                    : "");
        } else {
            chargeKpiSessionsValue.setText("—");
            chargeKpiSessionsUnit.setText("");
        }
        if (s.charges > 0) {
            chargeKpiAddedValue.setText((s.chargeEstimated ? "≈ " : "")
                    + JourneyMath.decimal(s.addedKwh, 1));
            chargeKpiAddedUnit.setText(s.chargeEstimated
                    ? getString(R.string.journey_kpi_added_unit) + " · "
                    + getString(R.string.journey_kpi_added_est)
                    : getString(R.string.journey_kpi_added_unit));
        } else {
            chargeKpiAddedValue.setText("—");
            chargeKpiAddedUnit.setText(getString(R.string.journey_kpi_added_unit));
        }
        boolean hasCost = s.charges > 0 && s.unpriced < s.charges && Double.isFinite(s.chargeCost);
        if (hasCost) {
            chargeKpiCostValue.setText(JourneyMath.moneyValue(s.chargeCost));
            if (s.pricedAddedKwh > 0) {
                chargeKpiCostUnit.setText("BYN · " + getString(R.string.journey_kpi_price_avg,
                        JourneyMath.decimal(s.chargeCost / s.pricedAddedKwh, 2)));
            } else {
                chargeKpiCostUnit.setText("BYN");
            }
            if (s.unpriced > 0) {
                chargeKpiCostUnit.setText(chargeKpiCostUnit.getText() + " · "
                        + getString(R.string.journey_kpi_price_unpriced, s.unpriced));
            }
        } else {
            chargeKpiCostValue.setText("—");
            if (s.charges > 0 && s.unpriced > 0) {
                chargeKpiCostUnit.setText(getString(R.string.journey_kpi_price_unpriced,
                        s.unpriced));
            } else {
                chargeKpiCostUnit.setText(getString(R.string.journey_kpi_price_none));
            }
        }
        if (s.charges > 0 && Double.isFinite(s.chargePeakKw)) {
            chargeKpiPowerValue.setText(JourneyMath.decimal(s.chargePeakKw, 1));
            if (Double.isFinite(s.chargeAvgKw) && s.chargeAvgKw > 0) {
                chargeKpiPowerUnit.setText(getString(R.string.journey_kpi_power_unit) + " · "
                        + getString(R.string.journey_kpi_power_sub,
                        JourneyMath.decimal(s.chargeAvgKw, 1)));
            } else {
                chargeKpiPowerUnit.setText(getString(R.string.journey_kpi_power_unit));
            }
        } else {
            chargeKpiPowerValue.setText("—");
            chargeKpiPowerUnit.setText(getString(R.string.journey_kpi_power_unit));
        }
    }

    private View chargeCard(Context c, JSONObject ch, double price, TimeZone tz) {
        View card = LayoutInflater.from(c).inflate(R.layout.item_charge_card, chargeList, false);
        long start = JourneyMath.optLong(ch, "startMs", 0L);
        long end = JourneyMath.optLong(ch, "endMs", 0L);
        double added = JourneyMath.added(ch);
        Integer socStart = JourneyMath.optIntOrNull(ch, "socStart");
        Integer socNow = JourneyMath.optIntOrNull(ch, "socNow");
        double power = JourneyMath.optDouble(ch, "powerKw");
        double peak = JourneyMath.optDouble(ch, "peakKw");
        boolean estimated = ch.optBoolean("estimated", false);
        double cost = JourneyMath.chargeCost(ch, price);
        double unitPrice = JourneyMath.chargePrice(ch, price);
        String title = getString(R.string.journey_charge_title_fmt,
                JourneyMath.clock(start, tz),
                end > 0 ? JourneyMath.clock(end, tz) : "—",
                JourneyMath.chargeDuration(end > start ? end - start : 0L));
        ((TextView) card.findViewById(R.id.chargeCardTitle)).setText(title);

        StringBuilder meta = new StringBuilder();
        meta.append(estimated
                ? getString(R.string.journey_kwh_plus_est, JourneyMath.decimal(added, 1))
                : getString(R.string.journey_kwh_plus, JourneyMath.decimal(added, 1)));
        if (socStart != null && socNow != null) {
            meta.append(" · ").append(getString(R.string.journey_soc_range, socStart, socNow));
        }
        if (Double.isFinite(power) && power > 0) {
            meta.append(" · ").append(Double.isFinite(peak) && peak > 0
                    ? getString(R.string.journey_power_peak, JourneyMath.decimal(power, 1),
                    JourneyMath.decimal(peak, 1))
                    : getString(R.string.journey_power_only, JourneyMath.decimal(power, 1)));
        }
        if (Double.isFinite(cost)) {
            meta.append(" · ");
            if (estimated) meta.append("≈ ");
            meta.append(JourneyMath.money(cost));
        }
        ((TextView) card.findViewById(R.id.chargeCardMeta)).setText(meta.toString());

        TextView badge = card.findViewById(R.id.chargeCardBadge);
        if (Double.isFinite(unitPrice)) {
            badge.setText(getString(R.string.journey_badge_tariff, JourneyMath.money(unitPrice)));
        } else {
            badge.setText(R.string.journey_badge_noprice);
        }

        ChargeBarView bar = card.findViewById(R.id.chargeCardBar);
        if (socStart != null && socNow != null) {
            bar.setVisibility(View.VISIBLE);
            bar.setRange(socStart, socNow);
        } else {
            bar.setVisibility(View.GONE);
        }
        FlymePress.bind(card);
        card.setOnClickListener(v -> showChargeDialog(ch));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 8);
        card.setLayoutParams(lp);
        return card;
    }

    // ------------------------------------------------------------- helpers

    private View groupHeader(Context c, String text, boolean first) {
        TextView h = new TextView(c);
        h.setText(text);
        h.setTextColor(c.getColor(R.color.flyme_label_level2));
        h.setTextSize(15f);
        h.setPadding(dp(c, 4), dp(c, first ? 6 : 14), dp(c, 4), dp(c, 6));
        return h;
    }

    private TextView emptyView(Context c, String text) {
        TextView tv = new TextView(c);
        tv.setText(text);
        tv.setTextColor(c.getColor(R.color.flyme_label_level2));
        tv.setTextSize(17f);
        tv.setPadding(dp(c, 8), dp(c, 16), dp(c, 8), dp(c, 12));
        return tv;
    }

    private String tripsWord(int n) {
        int m10 = n % 10;
        int m100 = n % 100;
        if (m10 == 1 && m100 != 11) return getString(R.string.journey_word_trip_one);
        if (m10 >= 2 && m10 <= 4 && (m100 < 10 || m100 >= 20)) {
            return getString(R.string.journey_word_trip_few);
        }
        return getString(R.string.journey_word_trip_many);
    }

    private String chargesWord(int n) {
        int m10 = n % 10;
        int m100 = n % 100;
        if (m10 == 1 && m100 != 11) return getString(R.string.journey_word_charge_one);
        if (m10 >= 2 && m10 <= 4 && (m100 < 10 || m100 >= 20)) {
            return getString(R.string.journey_word_charge_few);
        }
        return getString(R.string.journey_word_charge_many);
    }

    private void showTripFilter() {
        if (!isAdded()) return;
        final String[] labels = {
                getString(R.string.journey_filter_all),
                getString(R.string.journey_filter_route),
                getString(R.string.journey_filter_no_route),
                getString(R.string.journey_filter_distance),
                getString(R.string.journey_filter_energy)
        };
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.journey_filter_title_trips)
                .setItems(labels, (dialog, which) -> {
                    tripFilterMode = which;
                    updateFilterButtons();
                    refresh();
                })
                .show();
    }

    private void showChargeFilter() {
        if (!isAdded()) return;
        final String[] labels = {
                getString(R.string.journey_filter_all),
                getString(R.string.journey_filter_priced),
                getString(R.string.journey_filter_unpriced)
        };
        new FlymeDialogBuilder(requireContext())
                .setTitle(R.string.journey_filter_title_charges)
                .setItems(labels, (dialog, which) -> {
                    chargeFilterMode = which;
                    updateFilterButtons();
                    refresh();
                })
                .show();
    }

    private void updateFilterButtons() {
        if (tripFilter != null) {
            tripFilter.setText(tripFilterMode == TRIP_FILTER_ALL
                    ? getString(R.string.journey_filter)
                    : getString(R.string.journey_filter_active, tripFilterLabel(tripFilterMode)));
        }
        if (chargeFilter != null) {
            chargeFilter.setText(chargeFilterMode == CHARGE_FILTER_ALL
                    ? getString(R.string.journey_filter)
                    : getString(R.string.journey_filter_active, chargeFilterLabel(chargeFilterMode)));
        }
    }

    private String tripFilterLabel(int mode) {
        switch (mode) {
            case TRIP_FILTER_ROUTE: return getString(R.string.journey_filter_route);
            case TRIP_FILTER_NO_ROUTE: return getString(R.string.journey_filter_no_route);
            case TRIP_FILTER_DISTANCE: return getString(R.string.journey_filter_distance);
            case TRIP_FILTER_ENERGY: return getString(R.string.journey_filter_energy);
            default: return getString(R.string.journey_filter_all);
        }
    }

    private String chargeFilterLabel(int mode) {
        switch (mode) {
            case CHARGE_FILTER_PRICED: return getString(R.string.journey_filter_priced);
            case CHARGE_FILTER_UNPRICED: return getString(R.string.journey_filter_unpriced);
            default: return getString(R.string.journey_filter_all);
        }
    }

    // -------------------------------------------------------------- dialogs

    private void showTripDetail(JSONObject trip) {
        if (!isAdded()) return;
        Context c = requireContext();
        long start = JourneyMath.optLong(trip, "startMs", 0L);
        long end = JourneyMath.optLong(trip, "endMs", start);
        double km = JourneyMath.optDouble(trip, "km");
        double kwh = JourneyMath.used(trip);
        JourneyMath.TripCost costInfo = JourneyMath.tripCosts(
                TripStore.trips(c), TripStore.charges(c), TripStore.price(c)).get(start);
        double cost = costInfo != null ? costInfo.cost : Double.NaN;
        boolean estimated = trip.optBoolean("estimated", false);
        boolean route = trip.optBoolean("route", false);
        TimeZone tz = TimeZone.getDefault();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);

        RouteCanvasView routeView = new RouteCanvasView(c);
        LinearLayout.LayoutParams routeParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, route ? 240 : 110));
        box.addView(routeView, routeParams);
        routeView.setRoute(TrackStorage.read(c, start));

        TextView text = new TextView(c);
        text.setLineSpacing(0f, 1.15f);
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.journey_trip_line1_short,
                JourneyMath.clock(start, tz), JourneyMath.clock(end, tz),
                JourneyMath.number(km)));
        sb.append('\n').append(getString(R.string.journey_detail_speed,
                trip.optInt("avgKmh", 0), trip.optInt("maxKmh", 0)));
        if (Double.isFinite(kwh)) {
            String value = estimated
                    ? getString(R.string.journey_kwh_est, JourneyMath.decimal(kwh, 1))
                    : getString(R.string.journey_kwh, JourneyMath.decimal(kwh, 1));
            sb.append('\n').append(getString(R.string.journey_detail_energy, value));
        }
        if (Double.isFinite(cost)) {
            sb.append('\n').append(getString(R.string.journey_detail_cost,
                    (estimated ? "≈ " : "") + JourneyMath.money(cost)));
        }
        if (costInfo != null && Double.isFinite(costInfo.price)) {
            sb.append('\n').append(getString(R.string.journey_detail_trip_price,
                    JourneyMath.money(costInfo.price)));
        }
        Integer socStart = JourneyMath.optIntOrNull(trip, "socStart");
        Integer socEnd = JourneyMath.optIntOrNull(trip, "socEnd");
        if (socStart != null && socEnd != null) {
            sb.append('\n').append(getString(R.string.journey_detail_soc, socStart, socEnd));
        }
        text.setText(sb.toString());
        text.setTextColor(c.getColor(R.color.flyme_label_level1));
        text.setTextSize(18f);
        text.setPadding(0, dp(c, 14), 0, 0);
        box.addView(text);

        new FlymeDialogBuilder(c)
                .setTitle(R.string.journey_trip_detail_title)
                .setView(box)
                .setNegativeButton(R.string.ok, null)
                .show();
    }

    private void showChargeDialog(final JSONObject charge) {
        if (!isAdded()) return;
        final Context c = requireContext();
        final long start = JourneyMath.optLong(charge, "startMs", 0L);
        final long end = JourneyMath.optLong(charge, "endMs", 0L);
        final double price = TripStore.price(c);
        final TimeZone tz = TimeZone.getDefault();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);

        TextView info = new TextView(c);
        StringBuilder sb = new StringBuilder();
        sb.append(getString(R.string.journey_detail_charge_time, getString(
                R.string.journey_charge_title_fmt,
                JourneyMath.clock(start, tz),
                end > 0 ? JourneyMath.clock(end, tz) : "—",
                JourneyMath.chargeDuration(end > start ? end - start : 0L))));
        double added = JourneyMath.added(charge);
        boolean estimated = charge.optBoolean("estimated", false);
        sb.append('\n').append(getString(R.string.journey_detail_added,
                (estimated ? "≈ " : "") + JourneyMath.decimal(added, 1)));
        Integer socStart = JourneyMath.optIntOrNull(charge, "socStart");
        Integer socNow = JourneyMath.optIntOrNull(charge, "socNow");
        if (socStart != null && socNow != null) {
            int target = charge.optInt("targetPercent", 100);
            sb.append('\n').append(getString(R.string.journey_detail_soc_target,
                    socStart, socNow, target));
        }
        double power = JourneyMath.optDouble(charge, "powerKw");
        double peak = JourneyMath.optDouble(charge, "peakKw");
        if (Double.isFinite(power) && Double.isFinite(peak)) {
            sb.append('\n').append(getString(R.string.journey_detail_power,
                    JourneyMath.decimal(power, 1), JourneyMath.decimal(peak, 1)));
        } else if (Double.isFinite(peak)) {
            sb.append('\n').append(getString(R.string.journey_detail_power_peak_only,
                    JourneyMath.decimal(peak, 1)));
        }
        double unitPrice = JourneyMath.chargePrice(charge, price);
        double ownPrice = JourneyMath.ownChargePrice(charge);
        double cost = JourneyMath.chargeCost(charge, price);
        if (Double.isFinite(unitPrice)) {
            sb.append('\n').append(getString(Double.isFinite(ownPrice)
                    ? R.string.journey_detail_price
                    : R.string.journey_detail_price_default,
                    JourneyMath.money(unitPrice)));
        }
        if (Double.isFinite(cost)) {
            sb.append('\n').append(getString(R.string.journey_detail_cost,
                    (estimated ? "≈ " : "") + JourneyMath.money(cost)));
        }
        info.setText(sb.toString());
        info.setTextColor(c.getColor(R.color.flyme_label_level1));
        info.setTextSize(18f);
        info.setLineSpacing(0f, 1.15f);
        info.setPadding(0, 0, 0, dp(c, 12));
        box.addView(info);

        final EditText priceInput = new EditText(c);
        priceInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        priceInput.setHint(R.string.journey_charge_price_hint);
        priceInput.setTextColor(c.getColor(R.color.flyme_label_level1));
        priceInput.setHintTextColor(c.getColor(R.color.flyme_label_level2));
        priceInput.setTextSize(20f);
        double prefill = Double.NaN;
        double explicitSaved = JourneyMath.optDouble(charge, "pricePerKwh");
        if (Double.isFinite(explicitSaved) && explicitSaved > 0.0) {
            prefill = explicitSaved;
        } else if (Double.isFinite(ownPrice) && ownPrice > 0.0) {
            prefill = JourneyMath.round(ownPrice, 2);
        }
        if (Double.isFinite(prefill) && prefill > 0.0) {
            priceInput.setText(JourneyMath.decimal(prefill, 2));
            priceInput.setSelection(priceInput.getText().length());
        }
        box.addView(priceInput);
        final TextView preview = new TextView(c);
        preview.setTextColor(c.getColor(R.color.flyme_label_level2));
        preview.setTextSize(16f);
        preview.setPadding(0, dp(c, 8), 0, 0);
        box.addView(preview);
        bindPricePreview(priceInput, preview, c, added, estimated);
        MaterialButton delete = new MaterialButton(c, null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle);
        delete.setText(R.string.journey_delete_charge);
        delete.setTextSize(18f);
        LinearLayout.LayoutParams delParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 56));
        delParams.topMargin = dp(c, 14);
        box.addView(delete, delParams);
        final Dialog[] holder = new Dialog[1];
        delete.setOnClickListener(v -> {
            TripStore.removeCharge(c, start);
            Toast.makeText(c, R.string.journey_charge_removed, Toast.LENGTH_SHORT).show();
            if (holder[0] != null) holder[0].dismiss();
            refresh();
        });
        holder[0] = new FlymeDialogBuilder(c)
                .setTitle(R.string.journey_charge_detail_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.journey_save, (dialog, which) -> {
                    double value = parsePriceInput(priceInput.getText().toString());
                    if (Double.isNaN(value)) {
                        Toast.makeText(c, R.string.journey_charge_price_bad,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Double normalized = value > 0.0 ? value : null;
                    if (TripStore.setChargePrice(c, start, normalized)) {
                        Toast.makeText(c, R.string.journey_charge_price_saved,
                                Toast.LENGTH_SHORT).show();
                    }
                    refresh();
                })
                .show();
    }

    /** Ввод цены: запятая или точка, два знака после запятой; пусто/0 — без цены. */
    private static double parsePriceInput(String text) {
        String raw = text == null ? "" : text.trim().replace(',', '.');
        if (raw.isEmpty()) return 0.0;
        double value;
        try {
            value = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
        if (!Double.isFinite(value) || value < 0.0 || value > JourneyMath.MAX_PRICE) {
            return Double.NaN;
        }
        value = JourneyMath.round(value, 2);
        return Math.max(0.0, value);
    }

    private static String pricePreview(Context c, String text, double addedKwh,
                                       boolean estimated) {
        double value = parsePriceInput(text);
        if (Double.isNaN(value)) return c.getString(R.string.journey_charge_price_bad);
        if (value <= 0.0) return c.getString(R.string.journey_charge_price_none);
        if (!(addedKwh > 0.0)) {
            return c.getString(R.string.journey_charge_price_preview, "—");
        }
        double cost = addedKwh * value;
        return c.getString(R.string.journey_charge_price_preview,
                (estimated ? "≈ " : "") + JourneyMath.money(cost));
    }

    private static void bindPricePreview(EditText input, TextView preview, Context c,
                                         double addedKwh, boolean estimated) {
        preview.setText(pricePreview(c, input.getText().toString(), addedKwh, estimated));
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                preview.setText(pricePreview(c, s == null ? "" : s.toString(),
                        addedKwh, estimated));
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
    }

    private void showLiveChargePriceDialog(JourneyService.LiveCharge live) {
        if (!isAdded() || live == null) return;
        final Context c = requireContext();
        final long startMs = live.startMs;
        final double addedKwh = live.addedKwh;
        final boolean estimated = live.estimated;
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);

        TextView info = new TextView(c);
        info.setText(getString(R.string.journey_charge_price_added,
                JourneyMath.decimal(addedKwh, 1)));
        info.setTextColor(c.getColor(R.color.flyme_label_level1));
        info.setTextSize(18f);
        info.setPadding(0, 0, 0, dp(c, 8));
        box.addView(info);

        final EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint(R.string.journey_charge_price_hint);
        input.setTextColor(c.getColor(R.color.flyme_label_level1));
        input.setHintTextColor(c.getColor(R.color.flyme_label_level2));
        input.setTextSize(21f);
        double current = TripStore.pendingChargePrice(c, startMs);
        if (Double.isFinite(current) && current > 0.0) {
            input.setText(JourneyMath.decimal(current, 2));
            input.setSelection(input.getText().length());
        }
        box.addView(input);
        final TextView preview = new TextView(c);
        preview.setTextColor(c.getColor(R.color.flyme_label_level2));
        preview.setTextSize(16f);
        preview.setPadding(0, dp(c, 8), 0, 0);
        box.addView(preview);
        bindPricePreview(input, preview, c, addedKwh, estimated);

        new FlymeDialogBuilder(c)
                .setTitle(R.string.journey_charge_price_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.journey_save, (dialog, which) -> {
                    double value = parsePriceInput(input.getText().toString());
                    if (Double.isNaN(value)) {
                        Toast.makeText(c, R.string.journey_charge_price_bad,
                                Toast.LENGTH_SHORT).show();
                        return;
                    }
                    Double normalized = value > 0.0 ? value : null;
                    if (TripStore.setLivePrice(c, startMs, normalized)) {
                        Toast.makeText(c, R.string.journey_charge_price_saved,
                                Toast.LENGTH_SHORT).show();
                    }
                    refresh();
                })
                .show();
    }

    private void showPriceDialog() {
        if (!isAdded()) return;
        final Context c = requireContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 8), dp(c, 4), dp(c, 8), 0);
        final EditText input = new EditText(c);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setHint(R.string.journey_price_hint);
        input.setTextColor(c.getColor(R.color.flyme_label_level1));
        input.setHintTextColor(c.getColor(R.color.flyme_label_level2));
        input.setTextSize(21f);
        double current = TripStore.price(c);
        if (current > 0) {
            input.setText(JourneyMath.decimal(current, 2));
            input.setSelection(input.getText().length());
        }
        box.addView(input);
        new FlymeDialogBuilder(c)
                .setTitle(R.string.journey_price_title)
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.journey_save, (dialog, which) -> {
                    String raw = input.getText().toString().trim().replace(',', '.');
                    double value = 0;
                    if (!raw.isEmpty()) {
                        try {
                            value = Double.parseDouble(raw);
                        } catch (NumberFormatException e) {
                            Toast.makeText(c, R.string.journey_price_bad, Toast.LENGTH_SHORT).show();
                            return;
                        }
                    }
                    if (!Double.isFinite(value) || value < 0 || value > JourneyMath.MAX_PRICE) {
                        Toast.makeText(c, R.string.journey_price_bad, Toast.LENGTH_SHORT).show();
                        return;
                    }
                    TripStore.setPrice(c, JourneyMath.round(value, 2));
                    Toast.makeText(c, R.string.journey_price_saved, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .show();
    }

    private void confirmClearTrips() {
        if (!isAdded()) return;
        Context c = requireContext();
        FlymeDialog.showConfirm(c,
                getString(R.string.journey_clear_trips_confirm_title),
                getString(R.string.journey_clear_trips_confirm_msg),
                getString(R.string.confirm_yes), getString(R.string.cancel),
                () -> {
                    TripStore.clearTrips(requireContext());
                    refresh();
                });
    }

    private void confirmClearCharges() {
        if (!isAdded()) return;
        Context c = requireContext();
        FlymeDialog.showConfirm(c,
                getString(R.string.journey_clear_charges_confirm_title),
                getString(R.string.journey_clear_charges_confirm_msg),
                getString(R.string.confirm_yes), getString(R.string.cancel),
                () -> {
                    TripStore.clearCharges(requireContext());
                    refresh();
                });
    }

    private static boolean hasLocation(Context c) {
        return ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void requestLocationPermission() {
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOCATION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_LOCATION || !isAdded()) return;
        if (grantResults.length == 0
                || grantResults[0] != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(requireContext(), R.string.journey_permission, Toast.LENGTH_LONG).show();
        }
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    @Override
    public void onDestroyView() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroyView();
    }
}
