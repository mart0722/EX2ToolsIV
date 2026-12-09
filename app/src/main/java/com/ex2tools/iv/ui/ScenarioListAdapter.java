package com.ex2tools.iv.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.R;
import com.ex2tools.iv.scenarios.Scenario;

import java.util.ArrayList;
import java.util.List;

/** Список сценариев в левой панели. */
final class ScenarioListAdapter extends RecyclerView.Adapter<ScenarioListAdapter.VH> {

    interface Listener {
        void onSelect(Scenario scenario);

        void onToggle(Scenario scenario, boolean enabled);

        void onLongPress(Scenario scenario);
    }

    private final List<Scenario> items = new ArrayList<>();
    private final Listener listener;
    private String selectedId;

    ScenarioListAdapter(Listener listener) {
        this.listener = listener;
    }

    void submit(List<Scenario> list, String selectedId) {
        items.clear();
        if (list != null) items.addAll(list);
        this.selectedId = selectedId;
        notifyDataSetChanged();
    }

    void setSelected(String id) {
        selectedId = id;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_scenario, parent, false);
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Scenario scenario = items.get(position);
        holder.name.setText(scenario.name);
        holder.summary.setText(holder.itemView.getContext().getString(
                R.string.scenarios_item_summary,
                scenario.triggers.size(), scenario.conditions.size(), scenario.actions.size()));
        holder.itemView.setSelected(scenario.id.equals(selectedId));
        holder.enabled.setOnCheckedChangeListener(null);
        holder.enabled.setChecked(scenario.enabled);
        holder.enabled.setOnCheckedChangeListener((button, checked) -> {
            if (listener != null) listener.onToggle(scenario, checked);
        });
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) listener.onSelect(scenario);
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (listener != null) listener.onLongPress(scenario);
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView name;
        final TextView summary;
        final FlymeSwitch enabled;

        VH(@NonNull View itemView) {
            super(itemView);
            name = itemView.findViewById(R.id.scenarioItemName);
            summary = itemView.findViewById(R.id.scenarioItemSummary);
            enabled = itemView.findViewById(R.id.scenarioItemEnabled);
        }
    }
}
