package com.ex2tools.iv.ui;

import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.car.HvacDigitalPatch;
import com.ex2tools.iv.plugin.PluginState;
import com.ex2tools.iv.plugin.SystemUiPluginInstaller;
import com.ex2tools.iv.status.StatusDateSetting;
import com.ex2tools.iv.status.StatusDockSetting;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.status.WifiAutoBoot;
import com.ex2tools.iv.status.StatusPreviewHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class StatusBarFragment extends Fragment {

    private StatusPreviewRow rowTemp;
    private StatusPreviewRow rowDate;
    private StatusPreviewRow rowWifi;
    private StatusPreviewRow rowBattery;
    private StatusPreviewRow rowAux12v;
    private StatusPreviewRow rowTotal;
    private StatusPreviewRow rowTrip;
    private StatusPreviewRow rowCpu;
    private StatusPreviewRow rowBrightness;
    private StatusPreviewRow rowOverlay;
    private StatusPreviewRow rowSplit;
    private StatusPreviewRow rowUsb;
    private FlymeSwitchRow switchWifiAuto;
    private FlymeSwitchRow switchBatteryTenths;
    private FlymeSwitchRow switchHideDuringCall;
    private SeekBar brightnessSeek;
    private TextView brightnessLabel;
    private LinearLayout brightnessPanel;
    private FlymeSwitchRow switchDockEnabled;
    private View dockPanel;
    private SeekBar dockSlotsSeek;
    private SeekBar dockAlphaSeek;
    private TextView dockSlotsLabel;
    private TextView dockAlphaLabel;
    private FlymeSwitchRow switchHvacDigital;

    private Dialog hvacProgress;
    private boolean hvacBusy;

    private LinearLayout columns;
    private LinearLayout leftColumn;
    private LinearLayout rightColumn;
    private boolean wideLayout;
    private boolean layoutApplied;

    private Dialog dateProgress;
    private boolean dateBusy;
    private boolean binding;
    private boolean conflictDialogShowing;
    private boolean conflictNoticeShown;

    private final Handler previewHandler = new Handler(Looper.getMainLooper());
    private final Runnable previewTick = new Runnable() {
        @Override
        public void run() {
            updatePreviews();
            previewHandler.postDelayed(this, 1000L);
        }
    };

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (sharedPreferences, key) -> {
                if (!isAdded()) return;
                updateFromPrefs();
            };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_status_bar, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        Context c = requireContext();
        columns = view.findViewById(R.id.statusColumns);
        leftColumn = view.findViewById(R.id.statusLeftColumn);
        rightColumn = view.findViewById(R.id.statusRightColumn);
        rowTemp = view.findViewById(R.id.rowTemp);
        rowDate = view.findViewById(R.id.rowDate);
        rowWifi = view.findViewById(R.id.rowWifi);
        rowBattery = view.findViewById(R.id.rowBattery);
        rowAux12v = view.findViewById(R.id.rowAux12v);
        rowTotal = view.findViewById(R.id.rowTotal);
        rowTrip = view.findViewById(R.id.rowTrip);
        rowCpu = view.findViewById(R.id.rowCpu);
        rowBrightness = view.findViewById(R.id.rowBrightness);
        rowOverlay = view.findViewById(R.id.rowOverlay);
        rowSplit = view.findViewById(R.id.rowSplit);
        rowUsb = view.findViewById(R.id.rowUsb);
        switchWifiAuto = view.findViewById(R.id.switchWifiAuto);
        switchBatteryTenths = view.findViewById(R.id.switchBatteryTenths);
        switchHideDuringCall = view.findViewById(R.id.switchHideDuringCall);
        brightnessSeek = view.findViewById(R.id.brightnessSeek);
        brightnessLabel = view.findViewById(R.id.brightnessLabel);
        brightnessPanel = view.findViewById(R.id.brightnessPanel);
        switchDockEnabled = view.findViewById(R.id.switchDockEnabled);
        dockPanel = view.findViewById(R.id.dockPanel);
        dockSlotsSeek = view.findViewById(R.id.dockSlotsSeek);
        dockAlphaSeek = view.findViewById(R.id.dockAlphaSeek);
        dockSlotsLabel = view.findViewById(R.id.dockSlotsLabel);
        dockAlphaLabel = view.findViewById(R.id.dockAlphaLabel);

        rowTemp.setTitle(getString(R.string.status_temp_title));
        rowTemp.setDescription(getString(R.string.status_temp_note));
        rowDate.setTitle(getString(R.string.status_date_title));
        rowDate.setDescription(getString(R.string.status_date_note));
        rowWifi.setTitle(getString(R.string.status_wifi_title));
        rowWifi.setDescription(getString(R.string.status_wifi_note));
        rowBattery.setTitle(getString(R.string.battery_icon));
        rowBattery.setDescription(getString(R.string.status_battery_note));
        rowAux12v.setTitle(getString(R.string.status_aux12v_title));
        rowAux12v.setDescription(getString(R.string.status_aux12v_note));
        rowTotal.setTitle(getString(R.string.status_total_title));
        rowTotal.setDescription(getString(R.string.status_total_note));
        rowTrip.setTitle(getString(R.string.status_trip_title));
        rowTrip.setDescription(getString(R.string.status_trip_note));
        rowCpu.setTitle(getString(R.string.status_cpu_title));
        rowCpu.setDescription(getString(R.string.status_cpu_note));
        rowBrightness.setTitle(getString(R.string.status_brightness_title));
        rowBrightness.setDescription(getString(R.string.status_brightness_note));
        rowOverlay.setTitle(getString(R.string.status_overlay_toggle_title));
        rowOverlay.setDescription(getString(R.string.status_overlay_toggle_setting_note));
        rowSplit.setTitle(getString(R.string.status_split_title));
        rowSplit.setDescription(getString(R.string.status_split_note));
        rowUsb.setTitle(getString(R.string.usb_icon_hide_title));
        rowUsb.setDescription(getString(R.string.usb_icon_hide_note));

        View orderOpen = view.findViewById(R.id.statusOrderOpen);
        FlymePress.bind(orderOpen);
        orderOpen.setOnClickListener(v -> showOrderDialog());

        bind(rowTemp, "status_temp_ext_enabled", "temp");
        rowDate.setOnCheckedChangeListener((button, checked) -> {
            if (binding || dateBusy) return;
            if (checked && blockIfForeign()) {
                binding = true;
                rowDate.setChecked(false);
                binding = false;
                return;
            }
            beginDateToggle(checked);
        });
        bind(rowWifi, "status_wifi_enabled", "wifi");
        switchWifiAuto.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
            Prefs.setWifiAutoOnBoot(ctx, checked);
            StatusIconService.sync(ctx);
            WifiAutoBoot.sync(ctx);
        });
        bind(rowBattery, "status_battery_enabled", "battery");
        switchBatteryTenths.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
            Prefs.setStatusBatteryTenths(ctx, checked);
            StatusIconService.sync(ctx);
        });
        bind(rowAux12v, "status_aux12v_enabled", "aux12v");
        bind(rowTotal, "status_total_km_enabled", "total");
        bind(rowTrip, "status_trip_km_enabled", "trip");
        bind(rowCpu, "status_cpu_enabled", "cpu");
        bind(rowBrightness, "status_brightness_enabled", "brightness");
        bind(rowOverlay, "status_overlay_toggle_enabled", "overlay");
        bind(rowSplit, "status_split_enabled", "split");
        rowUsb.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            if (checked && blockIfForeign()) {
                binding = true;
                rowUsb.setChecked(false);
                binding = false;
                return;
            }
            Context ctx = requireContext();
            Prefs.setHideUsbIcon(ctx, checked);
            StatusIconService.sync(ctx);
        });

        switchHideDuringCall.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
            Prefs.setHideStatusIconsDuringCall(ctx, checked);
            StatusIconService.sync(ctx);
        });

        switchDockEnabled.setChecked(Prefs.statusDockEnabled(c));
        switchDockEnabled.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            if (checked && blockIfForeign()) {
                binding = true;
                switchDockEnabled.setChecked(false);
                binding = false;
                return;
            }
            Context ctx = requireContext();
            Prefs.setStatusDockEnabled(ctx, checked);
            StatusDockSetting.sync(ctx);
            updateDockUi(ctx);
            if (checked) {
                SystemUiPluginInstaller.ensurePatchedAsync(ctx, "dock");
            } else if (!SystemUiPluginInstaller.isNeeded(ctx)) {
                SystemUiPluginInstaller.restoreAsync(ctx, "dock-off");
            }
        });
        dockSlotsSeek.setMax(8);
        dockSlotsSeek.setProgress(Prefs.statusDockSlots(c) - 4);
        dockAlphaSeek.setMax(100);
        dockAlphaSeek.setProgress(Prefs.statusBarAlpha(c));
        dockSlotsSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                dockSlotsLabel.setText(getString(R.string.dock_slots_label, progress + 4));
                if (!fromUser) return;
                Context ctx = requireContext();
                if (blockIfForeign()) {
                    updateDockUi(ctx);
                    return;
                }
                Prefs.setStatusDockSlots(ctx, progress + 4);
                StatusDockSetting.sync(ctx);
                if (!SystemUiPluginInstaller.isPatched(ctx)) {
                    SystemUiPluginInstaller.ensurePatchedAsync(ctx, "dock-slots");
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        dockAlphaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                dockAlphaLabel.setText(getString(R.string.dock_alpha_label, progress));
                if (!fromUser) return;
                Context ctx = requireContext();
                if (blockIfForeign()) {
                    updateDockUi(ctx);
                    return;
                }
                Prefs.setStatusBarAlpha(ctx, progress);
                StatusDockSetting.sync(ctx);
                if (!SystemUiPluginInstaller.isPatched(ctx)) {
                    SystemUiPluginInstaller.ensurePatchedAsync(ctx, "dock-alpha");
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        switchHvacDigital = view.findViewById(R.id.switchHvacDigital);
        switchHvacDigital.setChecked(Prefs.hvacDigital(c));
        switchHvacDigital.setOnCheckedChangeListener((b, checked) -> {
            if (binding || hvacBusy) return;
            if (checked) {
                binding = true;
                switchHvacDigital.setChecked(false);
                binding = false;
                if (blockIfForeign()) return;
                Dialog confirm = FlymeDialog.showConfirm(c,
                        getString(R.string.hvac_digital_confirm_title),
                        getString(R.string.hvac_digital_confirm_message),
                        getString(R.string.confirm_yes),
                        getString(R.string.cancel),
                        () -> beginHvacDigital(true));
                if (confirm != null) {
                    confirm.setOnDismissListener(d -> {
                        if (hvacBusy) return;
                        binding = true;
                        switchHvacDigital.setChecked(false);
                        binding = false;
                    });
                }
            } else {
                beginHvacDigital(false);
            }
        });

        brightnessSeek.setMax(95);
        brightnessSeek.setProgress(Prefs.statusBrightnessPct(c) - 5);
        updateBrightnessLabel(Prefs.statusBrightnessPct(c));
        brightnessSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int pct = progress + 5;
                updateBrightnessLabel(pct);
                if (fromUser) Prefs.setStatusBrightnessPct(requireContext(), pct);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });

        columns.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyColumns(r - l));
        view.post(() -> applyColumns(columns.getWidth()));
        updateFromPrefs();
        updatePreviews();
        view.post(() -> {
            if (!isAdded() || !isVisible() || conflictNoticeShown) return;
            PluginState state = PluginState.detect(requireContext());
            if (state.isForeign()) {
                conflictNoticeShown = true;
                showPluginConflictDialog(state);
            }
        });
    }

    private boolean blockIfForeign() {
        if (!isAdded()) return true;
        PluginState state = PluginState.detect(requireContext());
        if (!state.isForeign()) return false;
        showPluginConflictDialog(state);
        return true;
    }

    private void showPluginConflictDialog(PluginState state) {
        if (!isAdded() || state == null || !state.isForeign() || conflictDialogShowing) return;
        conflictDialogShowing = true;
        Context ctx = requireContext();
        LogStore.add(ctx, "sysui plugin: conflict dialog " + state.kind()
                + " (" + state.describe(ctx) + "): " + state.detail());
        FlymeDialog.showMessage(ctx, getString(R.string.sysui_conflict_title),
                state.conflictMessage(ctx), getString(R.string.ok),
                () -> conflictDialogShowing = false);
    }

    private void bind(StatusPreviewRow row, String prefKey, String orderKey) {
        row.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            if (checked && blockIfForeign()) {
                binding = true;
                row.setChecked(false);
                binding = false;
                return;
            }
            Context c = requireContext();
            LogStore.add(c, "status toggle " + orderKey + "=" + checked);
            Prefs.setStatus(c, prefKey, checked);
            StatusIconService.sync(c);
            if (checked) {
                SystemUiPluginInstaller.ensurePatchedAsync(c, "status");
            } else if (!SystemUiPluginInstaller.isNeeded(c)) {
                SystemUiPluginInstaller.restoreAsync(c, "status-off");
            }
            updateFromPrefs();
            updatePreviews();
        });
    }

    private void applyColumns(int width) {
        if (!isAdded()) return;
        boolean wide = requireContext().getResources().getConfiguration().screenWidthDp >= 1150;
        if (layoutApplied && wide == wideLayout) return;
        layoutApplied = true;
        wideLayout = wide;
        columns.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams leftParams;
        LinearLayout.LayoutParams rightParams;
        if (wide) {
            leftParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            leftParams.setMarginEnd(dp(requireContext(), 24));
            rightParams = new LinearLayout.LayoutParams(dp(requireContext(), 560),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rightParams.topMargin = 0;
        } else {
            leftParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rightParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            rightParams.topMargin = dp(requireContext(), 32);
        }
        leftColumn.setLayoutParams(leftParams);
        rightColumn.setLayoutParams(rightParams);
    }

    private void updateFromPrefs() {
        if (!isAdded()) return;
        Context c = requireContext();
        boolean wifi = Prefs.statusWifi(c);
        boolean battery = Prefs.statusBattery(c);
        binding = true;
        rowTemp.setChecked(Prefs.statusTemp(c));
        if (!dateBusy) rowDate.setChecked(Prefs.statusDate(c));
        rowWifi.setChecked(wifi);
        switchWifiAuto.setChecked(wifi && Prefs.wifiAutoOnBoot(c));
        switchWifiAuto.setVisibility(wifi ? View.VISIBLE : View.GONE);
        rowBattery.setChecked(battery);
        switchBatteryTenths.setVisibility(battery ? View.VISIBLE : View.GONE);
        switchBatteryTenths.setChecked(Prefs.statusBatteryTenths(c));
        rowAux12v.setChecked(Prefs.statusAux12v(c));
        rowTotal.setChecked(Prefs.statusTotalKm(c));
        rowTrip.setChecked(Prefs.statusTripKm(c));
        rowCpu.setChecked(Prefs.statusCpu(c));
        rowBrightness.setChecked(Prefs.statusBrightness(c));
        brightnessPanel.setVisibility(Prefs.statusBrightness(c) ? View.VISIBLE : View.GONE);
        rowOverlay.setChecked(Prefs.statusOverlayToggle(c));
        rowSplit.setChecked(Prefs.statusSplit(c));
        rowUsb.setChecked(Prefs.hideUsbIcon(c));
        switchHideDuringCall.setChecked(Prefs.hideStatusIconsDuringCall(c));
        switchHvacDigital.setChecked(Prefs.hvacDigital(c));
        binding = false;
        brightnessSeek.setProgress(Prefs.statusBrightnessPct(c) - 5);
        updateBrightnessLabel(Prefs.statusBrightnessPct(c));
        updateDockUi(c);
    }

    private void updateDockUi(Context c) {
        if (switchDockEnabled == null || dockPanel == null) return;
        boolean old = binding;
        binding = true;
        boolean enabled = Prefs.statusDockEnabled(c);
        switchDockEnabled.setChecked(enabled);
        dockPanel.setVisibility(enabled ? View.VISIBLE : View.GONE);
        dockSlotsSeek.setProgress(Prefs.statusDockSlots(c) - 4);
        dockAlphaSeek.setProgress(Prefs.statusBarAlpha(c));
        dockSlotsLabel.setText(getString(R.string.dock_slots_label, Prefs.statusDockSlots(c)));
        dockAlphaLabel.setText(getString(R.string.dock_alpha_label, Prefs.statusBarAlpha(c)));
        binding = old;
    }

    private void updatePreviews() {
        if (!isAdded() || rowTemp == null) return;
        Context c = requireContext();
        rowTemp.setPreviewIcon(StatusPreviewHelper.icon(c, "temp"));
        rowDate.setPreviewText(StatusPreviewHelper.datePreview());
        rowWifi.setPreviewIcon(StatusPreviewHelper.icon(c, "wifi"));
        rowBattery.setPreviewIcon(StatusPreviewHelper.icon(c, "battery"));
        rowAux12v.setPreviewIcon(StatusPreviewHelper.icon(c, "aux12v"));
        rowTotal.setPreviewIcon(StatusPreviewHelper.icon(c, "total"));
        rowTrip.setPreviewIcon(StatusPreviewHelper.icon(c, "trip"));
        rowCpu.setPreviewIcon(StatusPreviewHelper.icon(c, "cpu"));
        rowBrightness.setPreviewIcon(StatusPreviewHelper.icon(c, "brightness"));
        rowOverlay.setPreviewIcon(StatusPreviewHelper.icon(c, "overlay"));
        rowSplit.setPreviewIcon(StatusPreviewHelper.icon(c, "split"));
        rowUsb.setPreviewIcon(StatusPreviewHelper.icon(c, "usb"));
    }

    private void updateBrightnessLabel(int pct) {
        if (brightnessLabel != null) {
            brightnessLabel.setText(getString(R.string.status_brightness_level)
                    + ": " + getString(R.string.status_brightness_fmt, pct));
        }
    }

    private void beginHvacDigital(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        hvacBusy = true;
        showHvacProgress(enable);
        new Thread(() -> {
            boolean ok;
            try {
                ok = enable ? HvacDigitalPatch.apply(app) : HvacDigitalPatch.remove(app);
            } catch (Throwable t) {
                LogStore.add(app, "hvac digital failed: " + t);
                ok = false;
            }
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(
                    () -> finishHvacDigital(enable, result, app));
        }, "hvac-digital").start();
    }

    private void showHvacProgress(boolean enable) {
        Context c = requireContext();
        if (hvacProgress != null) {
            try { hvacProgress.dismiss(); } catch (Throwable ignored) {}
        }
        hvacProgress = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        hvacProgress.requestWindowFeature(Window.FEATURE_NO_TITLE);
        hvacProgress.setContentView(R.layout.dialog_rvc_progress);
        hvacProgress.setCanceledOnTouchOutside(false);
        hvacProgress.setCancelable(false);
        TextView title = hvacProgress.findViewById(R.id.progressTitle);
        TextView message = hvacProgress.findViewById(R.id.progressMessage);
        ProgressBar bar = hvacProgress.findViewById(R.id.progressBar);
        title.setText(enable ? R.string.hvac_digital_applying
                : R.string.hvac_digital_removing);
        message.setText(R.string.hvac_digital_progress_message);
        bar.setIndeterminate(true);
        Window window = hvacProgress.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.52f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        hvacProgress.show();
    }

    private void finishHvacDigital(boolean enable, boolean ok, Context app) {
        hvacBusy = false;
        if (hvacProgress != null) {
            try { hvacProgress.dismiss(); } catch (Throwable ignored) {}
            hvacProgress = null;
        }
        if (ok) Prefs.setHvacDigital(app, enable);
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        switchHvacDigital.setChecked(ok ? enable : !enable);
        binding = false;
        if (ok) {
            // Цифровая температура в нижней панели рисуется runtime-патчем
            // SystemUI-плагина (Ex2TempBar в TemperatureView/DockOSDTemperatureView).
            if (enable) {
                SystemUiPluginInstaller.ensurePatchedAsync(app, "hvac-digital");
            } else if (!SystemUiPluginInstaller.isNeeded(app)) {
                SystemUiPluginInstaller.restoreAsync(app, "hvac-digital-off");
            }
            Toast.makeText(c, enable ? R.string.hvac_digital_enabled
                    : R.string.hvac_digital_disabled, Toast.LENGTH_SHORT).show();
        } else {
            String message = getString(R.string.hvac_digital_failed);
            String detail = HvacDigitalPatch.lastMessage();
            if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
            FlymeDialog.showMessage(c, getString(R.string.hvac_digital_title),
                    message, getString(R.string.ok), null);
        }
    }

    private void beginDateToggle(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        dateBusy = true;
        showDateProgress(enable);
        new Thread(() -> {
            boolean ok;
            try {
                if (enable) {
                    StatusDateSetting.apply(app, true);
                    ok = SystemUiPluginInstaller.ensurePatched(app, "date");
                    if (!ok) StatusDateSetting.apply(app, false);
                } else {
                    StatusDateSetting.apply(app, false);
                    boolean needed = Prefs.statusDockEnabled(app)
                            || Prefs.statusAny(app) || Prefs.hideUsbIcon(app)
                            || Prefs.hvacDigital(app)
                            || com.ex2tools.iv.home.HomeConfig.navEmbedWanted(app);
                    ok = needed || SystemUiPluginInstaller.restore(app);
                    if (!ok) StatusDateSetting.apply(app, true);
                }
            } catch (Throwable t) {
                LogStore.add(app, "status date toggle failed: " + t);
                ok = false;
                StatusDateSetting.apply(app, !enable);
            }
            boolean result = ok;
            new Handler(Looper.getMainLooper()).post(
                    () -> finishDateToggle(enable, result, app));
        }, "status-date").start();
    }

    private void showDateProgress(boolean enable) {
        Context c = requireContext();
        if (dateProgress != null) {
            try { dateProgress.dismiss(); } catch (Throwable ignored) {}
        }
        dateProgress = new Dialog(c, R.style.Theme_EX2ToolsIV_Dialog);
        dateProgress.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dateProgress.setContentView(R.layout.dialog_rvc_progress);
        dateProgress.setCanceledOnTouchOutside(false);
        dateProgress.setCancelable(false);
        TextView title = dateProgress.findViewById(R.id.progressTitle);
        TextView message = dateProgress.findViewById(R.id.progressMessage);
        ProgressBar bar = dateProgress.findViewById(R.id.progressBar);
        title.setText(enable ? R.string.status_date_applying
                : R.string.status_date_removing);
        message.setText(R.string.status_date_progress_message);
        bar.setIndeterminate(true);
        Window window = dateProgress.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.55f);
            window.setGravity(Gravity.CENTER);
            int width = (int) (c.getResources().getDisplayMetrics().widthPixels * 0.52f);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
        }
        dateProgress.show();
    }

    private void finishDateToggle(boolean enable, boolean ok, Context app) {
        dateBusy = false;
        if (dateProgress != null) {
            try { dateProgress.dismiss(); } catch (Throwable ignored) {}
            dateProgress = null;
        }
        if (ok) Prefs.setStatusDate(app, enable);
        if (!isAdded()) return;
        Context c = requireContext();
        binding = true;
        rowDate.setChecked(ok ? enable : !enable);
        binding = false;
        if (ok) {
            Toast.makeText(c, enable ? R.string.status_date_enabled
                    : R.string.status_date_disabled, Toast.LENGTH_SHORT).show();
        } else {
            String message = getString(R.string.status_date_failed);
            String detail = SystemUiPluginInstaller.lastMessage();
            if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
            FlymeDialog.showMessage(c, getString(R.string.status_date_title),
                    message, getString(R.string.ok), null);
        }
    }

    private void showOrderDialog() {
        if (!isAdded()) return;
        Context c = requireContext();
        View content = LayoutInflater.from(c).inflate(R.layout.dialog_status_order, null, false);
        LinearLayout list = content.findViewById(R.id.statusOrderList);
        TextView empty = content.findViewById(R.id.statusOrderEmpty);
        final Runnable[] render = new Runnable[1];
        render[0] = () -> {
            list.removeAllViews();
            List<String> order = Prefs.statusOrder(c);
            empty.setVisibility(order.isEmpty() ? View.VISIBLE : View.GONE);
            for (int i = 0; i < order.size(); i++) {
                final int index = i;
                final String key = order.get(i);
                LinearLayout row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(c, 64));

                TextView label = new TextView(c);
                label.setText(labelFor(c, key));
                label.setTextColor(c.getColor(R.color.flyme_label_level1));
                label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f);
                row.addView(label, new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                TextView up = orderButton(c, "↑", index > 0);
                if (index > 0) {
                    FlymePress.bind(up);
                    up.setOnClickListener(v -> moveOrder(c, index, index - 1, render[0]));
                }
                row.addView(up, orderButtonParams(c));

                TextView down = orderButton(c, "↓", index < order.size() - 1);
                if (index < order.size() - 1) {
                    FlymePress.bind(down);
                    down.setOnClickListener(v -> moveOrder(c, index, index + 1, render[0]));
                }
                LinearLayout.LayoutParams downParams = orderButtonParams(c);
                downParams.leftMargin = dp(c, 8);
                row.addView(down, downParams);

                list.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
            }
        };
        render[0].run();
        new FlymeDialogBuilder(c)
                .setView(content)
                .setNegativeButton(R.string.done, null)
                .show();
    }

    private void moveOrder(Context c, int from, int to, Runnable render) {
        if (blockIfForeign()) return;
        List<String> order = new ArrayList<>(Prefs.statusOrder(c));
        if (from < 0 || to < 0 || from >= order.size() || to >= order.size()) return;
        Collections.swap(order, from, to);
        Prefs.setStatusOrder(c, order);
        StatusIconService.refresh(c);
        SystemUiPluginInstaller.ensurePatchedAsync(c, "order");
        render.run();
        updatePreviews();
    }

    private TextView orderButton(Context c, String text, boolean enabled) {
        TextView button = new TextView(c);
        button.setText(text);
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
        button.setGravity(Gravity.CENTER);
        button.setTextColor(c.getColor(R.color.flyme_label_level1));
        button.setBackgroundResource(R.drawable.flyme_button_background);
        button.setEnabled(enabled);
        button.setClickable(enabled);
        button.setFocusable(enabled);
        button.setAlpha(enabled ? 1f : 0.3f);
        return button;
    }

    private LinearLayout.LayoutParams orderButtonParams(Context c) {
        return new LinearLayout.LayoutParams(dp(c, 56), dp(c, 56));
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    private static int labelRes(String key) {
        switch (key) {
            case "wifi":
                return R.string.status_wifi_title;
            case "battery":
                return R.string.status_battery_title;
            case "aux12v":
                return R.string.status_aux12v_title;
            case "temp":
                return R.string.status_temp_title;
            case "total":
                return R.string.status_total_title;
            case "trip":
                return R.string.status_trip_title;
            case "cpu":
                return R.string.status_cpu_title;
            case "brightness":
                return R.string.status_brightness_title;
            case "overlay":
                return R.string.status_overlay_short;
            case "split":
                return R.string.status_split_title;
            default:
                return R.string.status_bar_title;
        }
    }

    private static String labelFor(Context c, String key) {
        return c.getString(labelRes(key));
    }

    @Override
    public void onResume() {
        super.onResume();
        Prefs.get(requireContext()).registerOnSharedPreferenceChangeListener(prefListener);
        updateFromPrefs();
        previewHandler.removeCallbacks(previewTick);
        previewHandler.post(previewTick);
    }

    @Override
    public void onPause() {
        previewHandler.removeCallbacks(previewTick);
        Prefs.get(requireContext()).unregisterOnSharedPreferenceChangeListener(prefListener);
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        previewHandler.removeCallbacks(previewTick);
        if (dateProgress != null) {
            try { dateProgress.dismiss(); } catch (Throwable ignored) {}
            dateProgress = null;
        }
        if (hvacProgress != null) {
            try { hvacProgress.dismiss(); } catch (Throwable ignored) {}
            hvacProgress = null;
        }
        super.onDestroyView();
    }
}
