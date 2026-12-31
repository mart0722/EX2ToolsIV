package com.ex2tools.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

public final class JournalFragment extends Fragment {

    private static final String ARG_CHARGES = "charges";

    private boolean chargesMode;
    private int monthAgo;
    private LinearLayout list;
    private TextView syncStatus;
    private TextView summaryTitle;
    private TextView summaryBody;
    private TextView empty;
    private MaterialButton monthNow;
    private MaterialButton monthPrev;

    private final BroadcastReceiver journalRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            bind();
        }
    };

    static JournalFragment trips() {
        return create(false);
    }

    static JournalFragment charges() {
        return create(true);
    }

    private static JournalFragment create(boolean charges) {
        JournalFragment f = new JournalFragment();
        Bundle b = new Bundle();
        b.putBoolean(ARG_CHARGES, charges);
        f.setArguments(b);
        return f;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        chargesMode = getArguments() != null && getArguments().getBoolean(ARG_CHARGES, false);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_journal, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        constrainContentWidth(view);
        list = view.findViewById(R.id.list);
        syncStatus = view.findViewById(R.id.syncStatus);
        summaryTitle = view.findViewById(R.id.summaryTitle);
        summaryBody = view.findViewById(R.id.summaryBody);
        empty = view.findViewById(R.id.empty);
        monthNow = view.findViewById(R.id.monthNow);
        monthPrev = view.findViewById(R.id.monthPrev);
        monthNow.setOnClickListener(v -> {
            monthAgo = 0;
            bind();
        });
        monthPrev.setOnClickListener(v -> {
            monthAgo = 1;
            bind();
        });
        bind();
    }

    @Override
    public void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(PhoneRelayService.ACTION_JOURNAL);
        ContextCompat.registerReceiver(requireContext(), journalRx, f,
                ContextCompat.RECEIVER_NOT_EXPORTED);
        bind();
    }

    @Override
    public void onPause() {
        try {
            requireContext().unregisterReceiver(journalRx);
        } catch (Throwable ignored) {
        }
        super.onPause();
    }

    private void bind() {
        if (!isAdded() || list == null) return;
        Context c = requireContext();
        long synced = JournalStore.syncedAt(c);
        if (synced <= 0L) {
            syncStatus.setText(R.string.journal_waiting);
        } else {
            TimeZone tz = TimeZone.getDefault();
            long now = System.currentTimeMillis();
            syncStatus.setText(getString(R.string.journal_synced,
                    JournalMath.day(synced, now, tz), JournalMath.clock(synced, tz)));
        }
        paintMonthButtons();
        JSONArray trips = JournalStore.trips(c);
        JSONArray charges = JournalStore.charges(c);
        double price = JournalStore.price(c);
        long now = System.currentTimeMillis();
        JournalMath.MonthSummary s = JournalMath.month(trips, charges, price, now, monthAgo);
        if (chargesMode) {
            summaryTitle.setText(monthAgo == 0
                    ? R.string.journal_summary_charges
                    : R.string.journal_summary_charges_prev);
            String cost = Double.isFinite(s.chargeCost) ? JournalMath.money(s.chargeCost) : "—";
            summaryBody.setText(getString(R.string.journal_sum_charges,
                    s.charges, JournalMath.decimal(s.addedKwh, 1), cost, s.unpriced));
        } else {
            summaryTitle.setText(monthAgo == 0
                    ? R.string.journal_summary_trips
                    : R.string.journal_summary_trips_prev);
            String per100 = Double.isFinite(s.per100) ? JournalMath.decimal(s.per100, 1) : "—";
            String cost100 = Double.isFinite(s.costPer100) ? JournalMath.money(s.costPer100) : "—";
            summaryBody.setText(getString(R.string.journal_sum_trips,
                    s.trips, JournalMath.decimal(s.km, 1),
                    s.ms > 0L ? JournalMath.duration(s.ms) : "—",
                    per100, cost100));
        }
        list.removeAllViews();
        if (chargesMode) fillCharges(c, charges, price, now);
        else fillTrips(c, trips, charges, price, now);
    }

    private void fillTrips(Context c, JSONArray trips, JSONArray charges, double price, long now) {
        List<JSONObject> items = monthItems(trips, now);
        if (items.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            empty.setText(JournalStore.syncedAt(c) <= 0L
                    ? R.string.journal_empty_wait_trips : R.string.journal_no_trips);
            return;
        }
        empty.setVisibility(View.GONE);
        Map<Long, JournalMath.TripCost> costs = JournalMath.tripCosts(trips, charges, price);
        TimeZone tz = TimeZone.getDefault();
        String lastDay = null;
        LayoutInflater inflater = LayoutInflater.from(c);
        for (JSONObject t : items) {
            long start = JournalMath.optLong(t, "startMs", 0L);
            String day = JournalMath.day(start, now, tz);
            if (!day.equals(lastDay)) {
                addHeader(inflater, day);
                lastDay = day;
            }
            long end = JournalMath.optLong(t, "endMs", start);
            double km = JournalMath.optDouble(t, "km");
            double kwh = JournalMath.used(t);
            JournalMath.TripCost costInfo = costs.get(start);
            boolean estimated = t.optBoolean("estimated", false);
            View row = inflater.inflate(R.layout.item_journal_row, list, false);
            ((TextView) row.findViewById(R.id.title)).setText(getString(
                    R.string.journal_trip_title,
                    JournalMath.clock(start, tz), JournalMath.clock(end, tz),
                    JournalMath.number(km)));
            StringBuilder meta = new StringBuilder();
            int avg = t.optInt("avgKmh", 0);
            int max = t.optInt("maxKmh", 0);
            if (avg > 0 || max > 0) {
                meta.append(getString(R.string.journal_trip_speed, avg, max));
            }
            if (Double.isFinite(kwh)) {
                if (meta.length() > 0) meta.append(" · ");
                meta.append(estimated
                        ? getString(R.string.journal_kwh_est, JournalMath.decimal(kwh, 1))
                        : getString(R.string.journal_kwh, JournalMath.decimal(kwh, 1)));
            }
            if (costInfo != null && Double.isFinite(costInfo.cost)) {
                if (meta.length() > 0) meta.append(" · ");
                if (estimated) meta.append("≈ ");
                meta.append(JournalMath.money(costInfo.cost));
            }
            ((TextView) row.findViewById(R.id.meta)).setText(
                    meta.length() == 0 ? "—" : meta.toString());
            row.setOnClickListener(v -> JournalDetailActivity.openTrip(c, start));
            list.addView(row);
        }
    }

    private void fillCharges(Context c, JSONArray charges, double price, long now) {
        List<JSONObject> items = monthItems(charges, now);
        if (items.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            empty.setText(JournalStore.syncedAt(c) <= 0L
                    ? R.string.journal_empty_wait_charges : R.string.journal_no_charges);
            return;
        }
        empty.setVisibility(View.GONE);
        TimeZone tz = TimeZone.getDefault();
        String lastDay = null;
        LayoutInflater inflater = LayoutInflater.from(c);
        for (JSONObject ch : items) {
            long start = JournalMath.optLong(ch, "startMs", 0L);
            String day = JournalMath.day(start, now, tz);
            if (!day.equals(lastDay)) {
                addHeader(inflater, day);
                lastDay = day;
            }
            long end = JournalMath.optLong(ch, "endMs", 0L);
            double added = JournalMath.added(ch);
            Integer socStart = JournalMath.optIntOrNull(ch, "socStart");
            Integer socNow = JournalMath.optIntOrNull(ch, "socNow");
            boolean estimated = ch.optBoolean("estimated", false);
            double cost = JournalMath.chargeCost(ch, price);
            View row = inflater.inflate(R.layout.item_journal_row, list, false);
            ((TextView) row.findViewById(R.id.title)).setText(getString(
                    R.string.journal_charge_title,
                    JournalMath.clock(start, tz),
                    end > 0 ? JournalMath.clock(end, tz) : "—",
                    JournalMath.chargeDuration(end > start ? end - start : 0L)));
            StringBuilder meta = new StringBuilder();
            meta.append(estimated
                    ? getString(R.string.journal_kwh_plus_est, JournalMath.decimal(added, 1))
                    : getString(R.string.journal_kwh_plus, JournalMath.decimal(added, 1)));
            if (socStart != null && socNow != null) {
                meta.append(" · ").append(getString(R.string.journal_soc_range, socStart, socNow));
            }
            if (Double.isFinite(cost)) {
                meta.append(" · ");
                if (estimated) meta.append("≈ ");
                meta.append(JournalMath.money(cost));
            }
            ((TextView) row.findViewById(R.id.meta)).setText(meta.toString());
            row.setOnClickListener(v -> JournalDetailActivity.openCharge(c, start));
            list.addView(row);
        }
    }

    private List<JSONObject> monthItems(JSONArray arr, long now) {
        List<JSONObject> items = new ArrayList<>();
        if (arr == null) return items;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            long start = JournalMath.optLong(item, "startMs", 0L);
            if (JournalMath.inMonth(start, now, monthAgo)) items.add(item);
        }
        Collections.sort(items, (a, b) -> Long.compare(
                JournalMath.optLong(b, "startMs", 0L), JournalMath.optLong(a, "startMs", 0L)));
        return items;
    }

    private void addHeader(LayoutInflater inflater, String day) {
        View header = inflater.inflate(R.layout.item_journal_header, list, false);
        ((TextView) header.findViewById(R.id.header)).setText(day);
        list.addView(header);
    }

    private void paintMonthButtons() {
        monthNow.setEnabled(monthAgo != 0);
        monthPrev.setEnabled(monthAgo != 1);
    }

    private void constrainContentWidth(View view) {
        if (getResources().getConfiguration().screenWidthDp < 840) return;
        View content = view.findViewById(R.id.content);
        if (content == null) return;
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        content.setLayoutParams(lp);
    }
}
