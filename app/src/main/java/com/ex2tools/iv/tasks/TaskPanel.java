package com.ex2tools.iv.tasks;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.ui.FlymePress;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.List;

public final class TaskPanel {

    private final Context context;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Dialog dialog;
    private TaskAppsPickerDialog picker;
    private TaskListAdapter adapter;
    private TextView summary;
    private TextView empty;
    private TextView musicStatus;
    private View loading;
    private MaterialSwitch musicSwitch;
    private MaterialButton closeAllButton;
    private boolean loadingFlag;
    private boolean reloadQueued;
    private boolean binding;
    private long lastAvail;
    private long lastTotal;

    public TaskPanel(Context context) {
        this.context = context;
    }

    public boolean isShowing() {
        return dialog != null && dialog.isShowing();
    }

    public void show() {
        dialog = new Dialog(context, R.style.Theme_EX2ToolsIV_Dialog);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_tasks);
        dialog.setCanceledOnTouchOutside(true);

        Window window = dialog.getWindow();
        if (window != null) {
            window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.5f);
            window.setGravity(Gravity.CENTER);
            android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
            int w = Math.min(dp(960), (int) (dm.widthPixels * 0.74f));
            int h = Math.min(dp(678), dm.heightPixels - dp(24));
            window.setLayout(w, h);
        }

        RecyclerView list = dialog.findViewById(R.id.taskList);
        empty = dialog.findViewById(R.id.taskEmpty);
        summary = dialog.findViewById(R.id.taskSummary);
        loading = dialog.findViewById(R.id.taskLoading);
        musicStatus = dialog.findViewById(R.id.taskMusicStatus);
        musicSwitch = dialog.findViewById(R.id.taskMusicSwitch);
        closeAllButton = dialog.findViewById(R.id.taskCloseAll);
        FlymePress.bind(closeAllButton);

        list.setLayoutManager(new LinearLayoutManager(context));
        adapter = new TaskListAdapter(new TaskListAdapter.Listener() {
            @Override
            public void onToggleLock(TaskEntry entry) {
                toggleLock(entry);
            }

            @Override
            public void onClose(TaskEntry entry) {
                closeOne(entry);
            }
        });
        list.setAdapter(adapter);

        binding = true;
        musicSwitch.setChecked(Prefs.keepMusicApps(context));
        binding = false;
        updateMusicStatus();
        musicSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setKeepMusicApps(context, checked);
            LauncherWhitelistOverlay.syncAsync(context, "ui");
            updateMusicStatus();
            Toast.makeText(context, R.string.task_music_applying, Toast.LENGTH_SHORT).show();
        });

        ImageButton add = dialog.findViewById(R.id.taskAdd);
        FlymePress.bind(add);
        add.setOnClickListener(v -> openAddApps());
        ImageButton refresh = dialog.findViewById(R.id.taskRefresh);
        refresh.setOnClickListener(v -> load());
        ImageButton close = dialog.findViewById(R.id.taskDialogClose);
        close.setOnClickListener(v -> dismiss());
        View done = dialog.findViewById(R.id.taskDialogDone);
        FlymePress.bind(done);
        done.setOnClickListener(v -> dismiss());
        closeAllButton.setOnClickListener(v -> closeAll());
        dialog.setOnDismissListener(d -> {
            if (picker != null) {
                picker.dismiss();
                picker = null;
            }
            dialog = null;
            adapter = null;
        });
        dialog.show();
        load();
    }

    public void dismiss() {
        if (picker != null) {
            picker.dismiss();
            picker = null;
        }
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }

    private void openAddApps() {
        if (picker != null && picker.isShowing()) return;
        picker = TaskAppsPickerDialog.show(context, this::load);
    }

    private void load() {
        if (loadingFlag) {
            reloadQueued = true;
            return;
        }
        loadingFlag = true;
        if (loading != null) loading.setVisibility(View.VISIBLE);
        if (empty != null) empty.setVisibility(View.GONE);
        new Thread(() -> {
            List<TaskEntry> tasks = Tasks.load(context);
            long[] mem = Tasks.memoryInfo(context);
            handler.post(() -> {
                loadingFlag = false;
                if (dialog == null || adapter == null) return;
                lastAvail = mem[0];
                lastTotal = mem[1];
                if (loading != null) loading.setVisibility(View.GONE);
                adapter.setItems(tasks);
                if (empty != null) {
                    empty.setVisibility(tasks.isEmpty() ? View.VISIBLE : View.GONE);
                }
                updateSummary();
                if (reloadQueued) {
                    reloadQueued = false;
                    load();
                }
            });
        }, "ex2-tasks-load").start();
    }

    private void updateSummary() {
        if (summary == null) return;
        int locked = adapter == null ? 0 : adapter.lockedCount();
        String avail = Formatter.formatShortFileSize(context, lastAvail);
        String total = Formatter.formatShortFileSize(context, lastTotal);
        summary.setText(context.getString(R.string.task_summary_fmt, avail, total, locked));
    }

    private void updateMusicStatus() {
        if (musicStatus == null) return;
        musicStatus.setText(Prefs.keepMusicApps(context)
                ? R.string.task_music_on : R.string.task_music_off);
    }

    private void toggleLock(TaskEntry entry) {
        boolean locked = !entry.locked;
        Tasks.setLocked(context, entry, locked);
        entry.locked = locked;
        if (adapter != null) adapter.notifyEntry(entry);
        updateSummary();
        Toast.makeText(context, context.getString(
                locked ? R.string.task_pin_on : R.string.task_pin_off, entry.label),
                Toast.LENGTH_SHORT).show();
    }

    private void closeOne(TaskEntry entry) {
        if (entry == null) return;
        new Thread(() -> {
            Tasks.close(context, entry);
            handler.post(() -> {
                if (dialog == null) return;
                Toast.makeText(context, context.getString(
                        R.string.task_closed_one, entry.label), Toast.LENGTH_SHORT).show();
                load();
            });
        }, "ex2-tasks-close-one").start();
    }

    private void closeAll() {
        if (adapter == null) return;
        final List<TaskEntry> snapshot = adapter.items();
        FlymePress.setEnabled(closeAllButton, false);
        new Thread(() -> {
            String front = Tasks.foregroundPackage(context);
            int count = 0;
            for (TaskEntry entry : snapshot) {
                if (entry.locked) continue;
                if (front != null && front.equals(entry.packageName)) continue;
                if (Tasks.close(context, entry)) count++;
            }
            final int closed = count;
            handler.post(() -> {
                if (dialog == null) return;
                FlymePress.setEnabled(closeAllButton, true);
                Toast.makeText(context,
                        closed > 0 ? context.getString(R.string.task_closed_fmt, closed)
                                : context.getString(R.string.task_none_closed),
                        Toast.LENGTH_SHORT).show();
                load();
            });
        }, "ex2-tasks-close").start();
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
