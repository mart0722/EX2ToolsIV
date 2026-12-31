package com.ex2tools.phone;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;

import org.json.JSONObject;

import java.util.Map;
import java.util.TimeZone;

public final class JournalDetailActivity extends AppCompatActivity {

    private static final String EXTRA_KIND = "kind";
    private static final String EXTRA_START = "start";
    private static final String KIND_TRIP = "trip";
    private static final String KIND_CHARGE = "charge";

    static void openTrip(Context c, long startMs) {
        open(c, KIND_TRIP, startMs);
    }

    static void openCharge(Context c, long startMs) {
        open(c, KIND_CHARGE, startMs);
    }

    private static void open(Context c, String kind, long startMs) {
        Intent i = new Intent(c, JournalDetailActivity.class)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_START, startMs);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_detail);
        constrainContentWidth();
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        LinearLayout content = findViewById(R.id.content);
        String kind = getIntent().getStringExtra(EXTRA_KIND);
        long start = getIntent().getLongExtra(EXTRA_START, 0L);
        if (KIND_CHARGE.equals(kind)) {
            toolbar.setTitle(R.string.journal_charge_detail);
            bindCharge(content, start);
        } else {
            toolbar.setTitle(R.string.journal_trip_detail);
            bindTrip(content, start);
        }
    }

    private void bindTrip(LinearLayout content, long start) {
        JSONObject trip = JournalStore.findTrip(this, start);
        if (trip == null) {
            addRow(content, getString(R.string.journal_trip_detail), getString(R.string.journal_missing));
            return;
        }
        TimeZone tz = TimeZone.getDefault();
        long now = System.currentTimeMillis();
        long end = JournalMath.optLong(trip, "endMs", start);
        double km = JournalMath.optDouble(trip, "km");
        double kwh = JournalMath.used(trip);
        boolean estimated = trip.optBoolean("estimated", false);
        Map<Long, JournalMath.TripCost> costs = JournalMath.tripCosts(
                JournalStore.trips(this), JournalStore.charges(this), JournalStore.price(this));
        JournalMath.TripCost costInfo = costs.get(start);
        addRow(content, getString(R.string.journal_detail_when),
                JournalMath.day(start, now, tz) + ", "
                        + JournalMath.clock(start, tz) + " — " + JournalMath.clock(end, tz));
        addRow(content, getString(R.string.journal_detail_duration),
                JournalMath.duration(Math.max(0L, end - start)));
        addRow(content, getString(R.string.journal_detail_km),
                JournalMath.number(km) + " км");
        addRow(content, getString(R.string.journal_detail_speed),
                getString(R.string.journal_trip_speed,
                        trip.optInt("avgKmh", 0), trip.optInt("maxKmh", 0)));
        if (Double.isFinite(kwh)) {
            addRow(content, getString(R.string.journal_detail_energy),
                    estimated
                            ? getString(R.string.journal_kwh_est, JournalMath.decimal(kwh, 1))
                            : getString(R.string.journal_kwh, JournalMath.decimal(kwh, 1)));
        }
        Integer socStart = JournalMath.optIntOrNull(trip, "socStart");
        Integer socEnd = JournalMath.optIntOrNull(trip, "socEnd");
        if (socStart != null && socEnd != null) {
            addRow(content, getString(R.string.journal_detail_soc_label),
                    getString(R.string.journal_soc_range, socStart, socEnd));
        }
        if (costInfo != null && Double.isFinite(costInfo.cost)) {
            addRow(content, getString(R.string.journal_detail_cost_label),
                    (estimated ? "≈ " : "") + JournalMath.money(costInfo.cost));
        }
        if (costInfo != null && Double.isFinite(costInfo.price)) {
            addRow(content, getString(R.string.journal_detail_energy_price),
                    JournalMath.money(costInfo.price) + "/кВт·ч");
        }
        addRow(content, getString(R.string.journal_detail_route),
                trip.optBoolean("route", false)
                        ? getString(R.string.journal_route_yes)
                        : getString(R.string.journal_route_no));
    }

    private void bindCharge(LinearLayout content, long start) {
        JSONObject ch = JournalStore.findCharge(this, start);
        if (ch == null) {
            addRow(content, getString(R.string.journal_charge_detail), getString(R.string.journal_missing));
            return;
        }
        TimeZone tz = TimeZone.getDefault();
        long now = System.currentTimeMillis();
        long end = JournalMath.optLong(ch, "endMs", 0L);
        double added = JournalMath.added(ch);
        boolean estimated = ch.optBoolean("estimated", false);
        double price = JournalStore.price(this);
        double cost = JournalMath.chargeCost(ch, price);
        double unit = JournalMath.chargePrice(ch, price);
        addRow(content, getString(R.string.journal_detail_when),
                JournalMath.day(start, now, tz) + ", "
                        + JournalMath.clock(start, tz) + " — "
                        + (end > 0 ? JournalMath.clock(end, tz) : "—"));
        addRow(content, getString(R.string.journal_detail_duration),
                JournalMath.chargeDuration(end > start ? end - start : 0L));
        addRow(content, getString(R.string.journal_detail_added),
                estimated
                        ? getString(R.string.journal_kwh_plus_est, JournalMath.decimal(added, 1))
                        : getString(R.string.journal_kwh_plus, JournalMath.decimal(added, 1)));
        Integer socStart = JournalMath.optIntOrNull(ch, "socStart");
        Integer socNow = JournalMath.optIntOrNull(ch, "socNow");
        Integer target = JournalMath.optIntOrNull(ch, "targetPercent");
        if (socStart != null && socNow != null) {
            String soc = getString(R.string.journal_soc_range, socStart, socNow);
            if (target != null) soc = soc + " · цель " + target + "%";
            addRow(content, getString(R.string.journal_detail_soc_label), soc);
        }
        double power = JournalMath.optDouble(ch, "powerKw");
        double peak = JournalMath.optDouble(ch, "peakKw");
        if (Double.isFinite(peak) || Double.isFinite(power)) {
            String value;
            if (Double.isFinite(power) && Double.isFinite(peak)) {
                value = getString(R.string.journal_detail_power,
                        JournalMath.decimal(power, 1), JournalMath.decimal(peak, 1));
            } else if (Double.isFinite(peak)) {
                value = getString(R.string.journal_detail_power_peak, JournalMath.decimal(peak, 1));
            } else {
                value = JournalMath.decimal(power, 1) + " кВт";
            }
            addRow(content, getString(R.string.journal_detail_power_label), value);
        }
        if (Double.isFinite(unit)) {
            addRow(content, getString(R.string.journal_detail_price_label),
                    JournalMath.money(unit) + "/кВт·ч");
        }
        if (Double.isFinite(cost)) {
            addRow(content, getString(R.string.journal_detail_cost_label),
                    (estimated ? "≈ " : "") + JournalMath.money(cost));
        }
    }

    private void addRow(LinearLayout content, String label, String value) {
        View row = LayoutInflater.from(this).inflate(R.layout.item_detail_row, content, false);
        ((TextView) row.findViewById(R.id.label)).setText(label);
        ((TextView) row.findViewById(R.id.value)).setText(value);
        content.addView(row);
    }

    private void constrainContentWidth() {
        if (getResources().getConfiguration().screenWidthDp < 840) return;
        View content = findViewById(R.id.content);
        if (content == null) return;
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        content.setLayoutParams(lp);
        View toolbar = findViewById(R.id.toolbar);
        if (toolbar != null) {
            int screen = getResources().getDisplayMetrics().widthPixels;
            int max = getResources().getDimensionPixelSize(R.dimen.content_max_width);
            int inset = Math.max(0, (screen - max) / 2);
            toolbar.setPadding(inset, toolbar.getPaddingTop(), inset, toolbar.getPaddingBottom());
        }
    }
}
