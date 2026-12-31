package com.ex2tools.iv.tasks;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymePress;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class TaskListAdapter extends RecyclerView.Adapter<TaskListAdapter.VH> {

    public interface Listener {
        void onToggleLock(TaskEntry entry);

        void onClose(TaskEntry entry);
    }

    private final List<TaskEntry> items = new ArrayList<>();
    private final Listener listener;

    public TaskListAdapter(Listener listener) {
        this.listener = listener;
    }

    public void setItems(List<TaskEntry> list) {
        items.clear();
        if (list != null) items.addAll(list);
        notifyDataSetChanged();
    }

    public List<TaskEntry> items() {
        return new ArrayList<>(items);
    }

    public int lockedCount() {
        int count = 0;
        for (TaskEntry entry : items) {
            if (entry.locked) count++;
        }
        return count;
    }

    public void notifyEntry(TaskEntry entry) {
        int index = items.indexOf(entry);
        if (index >= 0) notifyItemChanged(index);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_task, parent, false);
        return new VH(view);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        TaskEntry entry = items.get(position);
        Context c = holder.itemView.getContext();
        holder.name.setText(entry.label);
        holder.pkg.setText(metadata(c, entry));
        if (entry.icon != null) holder.icon.setImageDrawable(entry.icon);
        else holder.icon.setImageResource(R.drawable.ic_service);

        if (entry.locked) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(R.string.task_badge_locked);
        } else if (entry.custom) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(R.string.task_badge_custom);
        } else {
            holder.badge.setVisibility(View.GONE);
        }
        holder.lock.setImageResource(R.drawable.ic_lock);
        holder.lock.setColorFilter(ContextCompat.getColor(c,
                entry.locked ? R.color.cyan : R.color.text_dim));
        holder.lock.setContentDescription(c.getString(
                entry.locked ? R.string.task_unlock : R.string.task_lock));
        holder.close.setColorFilter(ContextCompat.getColor(c, R.color.text_dim));

        FlymePress.bind(holder.lock);
        FlymePress.bind(holder.close);
        holder.lock.setOnClickListener(v -> listener.onToggleLock(entry));
        holder.close.setOnClickListener(v -> listener.onClose(entry));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static String metadata(Context c, TaskEntry entry) {
        StringBuilder text = new StringBuilder(entry.packageName);
        if (entry.memKb > 0) {
            long mb = Math.max(1L, Math.round(entry.memKb / 1024.0));
            text.append("  ·  ").append(String.format(Locale.US, "%d МБ", mb));
        } else if (entry.custom && entry.pid <= 0) {
            text.append("  ·  ").append(c.getString(R.string.task_not_running));
        }
        if (entry.custom) {
            text.append("  ·  ").append(c.getString(R.string.task_badge_custom));
        }
        return text.toString();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView pkg;
        final TextView badge;
        final ImageButton lock;
        final ImageButton close;

        VH(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.taskIcon);
            name = itemView.findViewById(R.id.taskName);
            pkg = itemView.findViewById(R.id.taskPackage);
            badge = itemView.findViewById(R.id.taskBadge);
            lock = itemView.findViewById(R.id.taskLock);
            close = itemView.findViewById(R.id.taskClose);
        }
    }
}
