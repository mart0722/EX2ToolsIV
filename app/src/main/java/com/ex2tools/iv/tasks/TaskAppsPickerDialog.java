package com.ex2tools.iv.tasks;

import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.AppsRepository;
import com.ex2tools.iv.apps.InstalledApp;
import com.ex2tools.iv.ui.AppsPickerAdapter;
import com.ex2tools.iv.ui.FlymePress;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Flyme-style picker for applications added to the floating task manager. */
public final class TaskAppsPickerDialog {

    public interface Listener {
        void onSaved();
    }

    private final Context context;
    private final Listener listener;
    private final Dialog dialog;
    private final LinkedHashSet<String> selected = new LinkedHashSet<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());

    private AppsPickerAdapter adapter;
    private TextView counter;
    private TextView empty;
    private TextView loading;

    public static TaskAppsPickerDialog show(Context context, Listener listener) {
        TaskAppsPickerDialog picker = new TaskAppsPickerDialog(context, listener);
        picker.open();
        return picker;
    }

    private TaskAppsPickerDialog(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
        this.selected.addAll(Prefs.taskCustomApps(context));

        dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_apps_picker);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setType(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (context.getResources().getDisplayMetrics().widthPixels * 0.66f);
            int height = (int) (context.getResources().getDisplayMetrics().heightPixels * 0.84f);
            window.setLayout(width, height);
        }

        ((TextView) dialog.findViewById(R.id.appsPickerTitle))
                .setText(R.string.task_add_title);
        ((TextView) dialog.findViewById(R.id.appsPickerSubtitle))
                .setText(R.string.task_add_subtitle);
        counter = dialog.findViewById(R.id.appsPickerCounter);
        empty = dialog.findViewById(R.id.appsPickerEmpty);
        loading = dialog.findViewById(R.id.appsPickerLoading);

        RecyclerView list = dialog.findViewById(R.id.appsPickerList);
        list.setLayoutManager(new LinearLayoutManager(context));
        adapter = new AppsPickerAdapter(selected, new AppsPickerAdapter.Listener() {
            @Override
            public void onSelectionChanged(int count) {
                updateCounter();
            }

            @Override
            public void onLimitReached() {
            }
        }, 0);
        list.setAdapter(adapter);

        EditText search = dialog.findViewById(R.id.appsPickerSearch);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                adapter.filter(s == null ? "" : s.toString());
                updateEmpty();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        TextView cancel = dialog.findViewById(R.id.appsPickerCancel);
        TextView save = dialog.findViewById(R.id.appsPickerSave);
        FlymePress.bind(cancel);
        FlymePress.bind(save);
        cancel.setOnClickListener(v -> dialog.dismiss());
        save.setOnClickListener(v -> {
            Prefs.setTaskCustomApps(context, currentSelection());
            dialog.dismiss();
            if (listener != null) listener.onSaved();
        });

        updateCounter();
        dialog.setOnDismissListener(d -> io.shutdownNow());
    }

    public boolean isShowing() {
        return dialog.isShowing();
    }

    public void dismiss() {
        if (dialog.isShowing()) dialog.dismiss();
    }

    private void open() {
        dialog.show();
        load();
    }

    private void load() {
        loading.setVisibility(View.VISIBLE);
        empty.setVisibility(View.GONE);
        io.execute(() -> {
            List<InstalledApp> apps = loadChoices(context.getApplicationContext());
            main.post(() -> {
                if (!dialog.isShowing()) return;
                pruneMissing(apps);
                adapter.setItems(apps);
                loading.setVisibility(View.GONE);
                updateEmpty();
            });
        });
    }

    private static List<InstalledApp> loadChoices(Context context) {
        List<InstalledApp> all = AppsRepository.loadLaunchable(context);
        List<InstalledApp> out = new ArrayList<>();
        for (InstalledApp app : all) {
            if (app == null || !Tasks.canAdd(context, app.packageName)) continue;
            out.add(app);
        }
        return out;
    }

    private LinkedHashSet<String> currentSelection() {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        PackageManager pm = context.getPackageManager();
        for (String pkg : selected) {
            if (!Tasks.canAdd(context, pkg)) continue;
            try {
                pm.getApplicationInfo(pkg, 0);
                out.add(pkg);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private void pruneMissing(List<InstalledApp> apps) {
        LinkedHashSet<String> available = new LinkedHashSet<>();
        for (InstalledApp app : apps) available.add(app.packageName);
        selected.retainAll(available);
        updateCounter();
    }

    private void updateCounter() {
        if (counter != null) {
            counter.setText(context.getString(R.string.task_add_counter, selected.size()));
        }
    }

    private void updateEmpty() {
        if (empty == null) return;
        boolean show = loading.getVisibility() != View.VISIBLE
                && adapter != null && adapter.getItemCount() == 0;
        if (show && adapter != null) {
            empty.setText(adapter.totalCount() == 0
                    ? R.string.widgets_apps_empty : R.string.widgets_apps_not_found);
        }
        empty.setVisibility(show ? View.VISIBLE : View.GONE);
    }
}
