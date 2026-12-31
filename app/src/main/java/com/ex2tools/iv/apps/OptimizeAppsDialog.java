package com.ex2tools.iv.apps;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymePress;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class OptimizeAppsDialog {

    private OptimizeAppsDialog() {
    }

    public static void show(Context context) {
        Context app = context.getApplicationContext();
        Dialog dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_apps_optimize);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.66f);
            int height = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.84f);
            window.setLayout(width, height);
        }

        RecyclerView list = dialog.findViewById(R.id.optimizeList);
        TextView empty = dialog.findViewById(R.id.optimizeEmpty);
        TextView loading = dialog.findViewById(R.id.optimizeLoading);
        TextView close = dialog.findViewById(R.id.optimizeClose);
        TextView modeProfile = dialog.findViewById(R.id.optimizeModeProfile);
        TextView modeSpeed = dialog.findViewById(R.id.optimizeModeSpeed);
        TextView modeHint = dialog.findViewById(R.id.optimizeModeHint);
        FlymePress.bind(close);
        FlymePress.bind(modeProfile);
        FlymePress.bind(modeSpeed);
        close.setOnClickListener(v -> dialog.dismiss());

        Adapter adapter = new Adapter();
        adapter.setMode(Prefs.appsOptimizeMode(app));
        bindModeButtons(modeProfile, modeSpeed, modeHint, adapter.getMode());
        modeProfile.setOnClickListener(v -> {
            if (!modeProfile.isEnabled()) return;
            Prefs.setAppsOptimizeMode(app, Prefs.OPTIMIZE_SPEED_PROFILE);
            adapter.setMode(Prefs.OPTIMIZE_SPEED_PROFILE);
            bindModeButtons(modeProfile, modeSpeed, modeHint, adapter.getMode());
        });
        modeSpeed.setOnClickListener(v -> {
            if (!modeSpeed.isEnabled()) return;
            Prefs.setAppsOptimizeMode(app, Prefs.OPTIMIZE_SPEED);
            adapter.setMode(Prefs.OPTIMIZE_SPEED);
            bindModeButtons(modeProfile, modeSpeed, modeHint, adapter.getMode());
        });
        list.setLayoutManager(new LinearLayoutManager(context));
        list.setAdapter(adapter);

        Handler main = new Handler(Looper.getMainLooper());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        dialog.setOnDismissListener(d -> executor.shutdownNow());

        adapter.setListener(entry -> {
            if (entry.busy || AppOptimize.meetsMode(entry.status, entry.hasProfile, adapter.getMode())) {
                return;
            }
            int index = adapter.indexOf(entry.packageName);
            if (index < 0) return;
            adapter.set(index, entry.withBusy(true));
            setModeEnabled(modeProfile, modeSpeed, false);
            executor.execute(() -> {
                AppOptimize.Entry updated = AppOptimize.optimize(app, entry);
                main.post(() -> {
                    int i = adapter.indexOf(entry.packageName);
                    if (i >= 0) adapter.set(i, updated);
                    setModeEnabled(modeProfile, modeSpeed, !adapter.anyBusy());
                    if (!updated.optimized) {
                        Toast.makeText(context, R.string.apps_optimize_failed, Toast.LENGTH_SHORT)
                                .show();
                    }
                });
            });
        });

        loading.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        list.setVisibility(View.INVISIBLE);
        executor.execute(() -> {
            List<AppOptimize.Entry> entries = AppOptimize.loadUserApps(app);
            main.post(() -> {
                loading.setVisibility(View.GONE);
                adapter.replace(entries);
                boolean noItems = entries.isEmpty();
                empty.setVisibility(noItems ? View.VISIBLE : View.GONE);
                list.setVisibility(noItems ? View.GONE : View.VISIBLE);
            });
        });

        dialog.show();
    }

    private static void setModeEnabled(TextView profile, TextView speed, boolean enabled) {
        FlymePress.setEnabled(profile, enabled);
        FlymePress.setEnabled(speed, enabled);
    }

    private static void bindModeButtons(TextView profile, TextView speed,
                                        TextView hint, String mode) {
        boolean full = Prefs.OPTIMIZE_SPEED.equals(mode);
        paintMode(profile, !full);
        paintMode(speed, full);
        hint.setText(full
                ? R.string.apps_optimize_mode_speed_hint
                : R.string.apps_optimize_mode_profile_hint);
    }

    private static void paintMode(TextView button, boolean selected) {
        button.setBackgroundResource(selected
                ? R.drawable.flyme_scan_button_background
                : R.drawable.flyme_button_background);
        button.setTextColor(selected
                ? contextColor(button, R.color.flyme_white)
                : contextColor(button, R.color.flyme_label_level1));
        button.setSelected(selected);
    }

    private static int contextColor(View view, int color) {
        return view.getContext().getColor(color);
    }

    private static final class Adapter extends RecyclerView.Adapter<Adapter.Holder> {
        interface Listener {
            void onOptimize(AppOptimize.Entry entry);
        }

        private final List<AppOptimize.Entry> items = new ArrayList<>();
        private Listener listener;
        private String mode = Prefs.OPTIMIZE_SPEED_PROFILE;

        void setListener(Listener listener) {
            this.listener = listener;
        }

        void setMode(String mode) {
            this.mode = Prefs.OPTIMIZE_SPEED.equals(mode)
                    ? Prefs.OPTIMIZE_SPEED : Prefs.OPTIMIZE_SPEED_PROFILE;
            notifyDataSetChanged();
        }

        String getMode() {
            return mode;
        }

        boolean anyBusy() {
            for (AppOptimize.Entry item : items) {
                if (item.busy) return true;
            }
            return false;
        }

        void replace(List<AppOptimize.Entry> next) {
            items.clear();
            items.addAll(next);
            notifyDataSetChanged();
        }

        int indexOf(String packageName) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i).packageName.equals(packageName)) return i;
            }
            return -1;
        }

        void set(int index, AppOptimize.Entry entry) {
            items.set(index, entry);
            notifyItemChanged(index);
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View view = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_app_optimize, parent, false);
            return new Holder(view);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            AppOptimize.Entry entry = items.get(position);
            holder.name.setText(entry.label);
            holder.pkg.setText(entry.packageName);
            if (entry.icon != null) holder.icon.setImageDrawable(entry.icon);
            else holder.icon.setImageResource(R.mipmap.ic_launcher);

            Context c = holder.itemView.getContext();
            boolean done = AppOptimize.meetsMode(entry.status, entry.hasProfile, mode);
            if (entry.busy) {
                holder.status.setText(R.string.apps_optimize_running);
                holder.action.setText(R.string.apps_optimize_running);
                holder.action.setEnabled(false);
            } else if (done) {
                holder.status.setText(c.getString(R.string.apps_optimize_done, entry.status));
                holder.action.setText(R.string.apps_optimize_done_short);
                holder.action.setEnabled(false);
            } else if (Prefs.OPTIMIZE_SPEED.equals(mode)
                    && ("speed-profile".equals(entry.status)
                    || "everything-profile".equals(entry.status))) {
                holder.status.setText(c.getString(R.string.apps_optimize_need_speed, entry.status));
                holder.action.setText(R.string.apps_optimize_action);
                holder.action.setEnabled(true);
            } else {
                holder.status.setText(c.getString(R.string.apps_optimize_status, entry.status));
                holder.action.setText(R.string.apps_optimize_action);
                holder.action.setEnabled(true);
            }
            holder.action.setOnClickListener(v -> {
                if (listener != null) listener.onOptimize(entry);
            });
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static final class Holder extends RecyclerView.ViewHolder {
            final ImageView icon;
            final TextView name;
            final TextView pkg;
            final TextView status;
            final MaterialButton action;

            Holder(@NonNull View itemView) {
                super(itemView);
                icon = itemView.findViewById(R.id.optimizeIcon);
                name = itemView.findViewById(R.id.optimizeName);
                pkg = itemView.findViewById(R.id.optimizePackage);
                status = itemView.findViewById(R.id.optimizeStatus);
                action = itemView.findViewById(R.id.optimizeAction);
            }
        }
    }
}
