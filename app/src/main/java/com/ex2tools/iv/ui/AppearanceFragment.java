package com.ex2tools.iv.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.fragment.app.Fragment;

import android.os.Handler;
import android.os.Looper;
import android.widget.SeekBar;
import android.widget.TextView;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.home.HomeConfig;
import com.ex2tools.iv.phone.PhoneAlertSound;
import com.ex2tools.iv.phone.PhoneMirrorService;
import com.ex2tools.iv.phone.PhoneSoundDialog;
import com.ex2tools.iv.plugin.SystemUiPluginInstaller;
import com.ex2tools.iv.screenshot.ScreenshotButtonService;
import com.ex2tools.iv.tasks.TaskManagerButtonService;
import com.ex2tools.iv.widgets.StockLauncherCards;

/** Интерфейс → Оформление и меню: тема, плавающие кнопки, вкладки меню, карточки Flyme Auto. */
public final class AppearanceFragment extends Fragment {

    private FlymeSegmentedGroup themeGroup;
    private FlymeSwitchRow switchFastWidgetResponse;
    private FlymeSwitchRow switchScreenshotButton;
    private FlymeSwitchRow switchTaskButton;
    private FlymeSwitchRow switchClimate;
    private FlymeSwitchRow switchScenarios;
    private FlymeSwitchRow switchNavEmbed;
    private FlymeSwitchRow switchPhoneMirror;
    private FlymeSwitchRow switchPhoneClipboard;
    private TextView navAppButton;
    private TextView phoneMirrorSizeValue;
    private boolean binding;
    private boolean sysUiBusy;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (sharedPreferences, key) -> {
                if (!isAdded()) return;
                updateFromPrefs();
            };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_appearance, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        Context c = requireContext();
        themeGroup = view.findViewById(R.id.themeGroup);
        switchFastWidgetResponse = view.findViewById(R.id.switchFastWidgetResponse);
        switchScreenshotButton = view.findViewById(R.id.switchScreenshotButton);
        switchTaskButton = view.findViewById(R.id.switchTaskButton);
        switchClimate = view.findViewById(R.id.switchClimate);
        switchScenarios = view.findViewById(R.id.switchScenarios);
        switchNavEmbed = view.findViewById(R.id.switchNavEmbed);
        switchPhoneMirror = view.findViewById(R.id.switchPhoneMirror);
        switchPhoneClipboard = view.findViewById(R.id.switchPhoneClipboard);
        navAppButton = view.findViewById(R.id.settingsNavApp);
        phoneMirrorSizeValue = view.findViewById(R.id.phoneMirrorSizeValue);

        binding = true;
        themeGroup.check(themeButton(Prefs.themeMode(c)));
        binding = false;
        themeGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked || binding) return;
            int mode = checkedId == R.id.themeLight ? 1 : checkedId == R.id.themeDark ? 2 : 0;
            Prefs.setThemeMode(requireContext(), mode);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).dropHiddenFragments();
            }
            AppCompatDelegate.setDefaultNightMode(mode == 1
                    ? AppCompatDelegate.MODE_NIGHT_NO
                    : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES
                    : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        });

        switchFastWidgetResponse.setChecked(Prefs.fastWidgetResponse(c));
        switchFastWidgetResponse.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setFastWidgetResponse(requireContext(), checked);
        });

        switchScreenshotButton.setChecked(Prefs.screenshotButton(c));
        switchScreenshotButton.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setScreenshotButton(requireContext(), checked);
            ScreenshotButtonService.sync(requireContext());
        });

        switchTaskButton.setChecked(Prefs.taskButton(c));
        switchTaskButton.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setTaskButton(requireContext(), checked);
            if (checked && !android.provider.Settings.canDrawOverlays(requireContext())) {
                Toast.makeText(requireContext(), R.string.overlay_permission_needed,
                        Toast.LENGTH_LONG).show();
                if (requireActivity() instanceof MainActivity) {
                    ((MainActivity) requireActivity()).openOverlaySettings();
                }
            }
            TaskManagerButtonService.sync(requireContext());
        });

        switchClimate.setChecked(Prefs.climateUiVisible(c));
        switchClimate.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Context ctx = requireContext();
            Prefs.setClimateUiVisible(ctx, checked);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).refreshClimateNav();
            }
        });

        switchScenarios.setChecked(Prefs.scenariosVisible(c));
        switchScenarios.setOnCheckedChangeListener((button, checked) -> {
            if (binding) return;
            Prefs.setScenariosVisible(requireContext(), checked);
            if (requireActivity() instanceof MainActivity) {
                ((MainActivity) requireActivity()).refreshScenariosNav();
            }
            com.ex2tools.iv.scenarios.ScenarioService.sync(requireContext());
        });

        view.findViewById(R.id.widgetStockCardsHide)
                .setOnClickListener(v -> setStockCardsHidden(c, true));
        view.findViewById(R.id.widgetStockCardsShow)
                .setOnClickListener(v -> setStockCardsHidden(c, false));

        bindPortedSettings(view, c);
        updateFromPrefs();
    }

    private void bindPortedSettings(View view, Context c) {
        switchNavEmbed.setChecked(HomeConfig.navEmbedEnabled(c));
        switchNavEmbed.setOnCheckedChangeListener((b, checked) -> {
            if (binding || sysUiBusy) return;
            beginNavEmbedToggle(checked);
        });

        updateNavAppRow(navAppButton);
        navAppButton.setOnClickListener(v -> AppsPickerDialog.showSingle(c,
                HomeConfig.navPackage(c),
                getString(R.string.nav_picker_title), getString(R.string.nav_picker_subtitle),
                pkg -> {
                    HomeConfig.setNavPackage(c, pkg);
                    updateNavAppRow(navAppButton);
                }));

        switchPhoneMirror.setChecked(Prefs.phoneMirror(c));
        switchPhoneMirror.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setPhoneMirror(c, checked);
            if (!checked) PhoneMirrorService.dismissBanner();
            PhoneMirrorService.sync(c);
        });
        switchPhoneClipboard.setChecked(Prefs.phoneClipboard(c));
        switchPhoneClipboard.setOnCheckedChangeListener((b, checked) -> {
            if (binding) return;
            Prefs.setPhoneClipboard(c, checked);
        });
        view.findViewById(R.id.settingsPhoneSound).setOnClickListener(v ->
                PhoneSoundDialog.show(c, id -> Toast.makeText(c,
                        getString(R.string.phone_sound_current_fmt,
                                PhoneAlertSound.label(c, id)),
                        Toast.LENGTH_SHORT).show()));

        SeekBar size = view.findViewById(R.id.phoneMirrorSize);
        int progress = Prefs.phoneMirrorSize(c);
        size.setProgress(progress);
        updatePhoneMirrorSizeLabel(progress);
        size.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) {
                updatePhoneMirrorSizeLabel(value);
                if (!fromUser) return;
                Prefs.setPhoneMirrorSize(requireContext(), value);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                Prefs.setPhoneMirrorSize(requireContext(), seekBar.getProgress());
            }
        });
    }

    private void updatePhoneMirrorSizeLabel(int progress) {
        if (phoneMirrorSizeValue == null) return;
        phoneMirrorSizeValue.setText(getString(R.string.phone_mirror_size_fmt, progress));
    }

    private void updateNavAppRow(TextView button) {
        if (button == null || !isAdded()) return;
        Context c = requireContext();
        String name;
        String pkg = HomeConfig.navPackage(c);
        if (!HomeConfig.navPackageChosen(c)) {
            name = getString(R.string.settings_nav_app_default_name);
        } else {
            try {
                android.content.pm.PackageManager pm = c.getPackageManager();
                name = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
            } catch (Throwable t) {
                name = getString(R.string.settings_nav_app_missing, pkg);
            }
        }
        button.setText(getString(R.string.settings_nav_app_row, name));
    }

    private void beginNavEmbedToggle(final boolean enable) {
        final Context app = requireContext().getApplicationContext();
        sysUiBusy = true;
        binding = true;
        if (switchNavEmbed != null) switchNavEmbed.setChecked(!enable);
        binding = false;
        Toast.makeText(requireContext(),
                enable ? R.string.systemui_vdsafe_applying : R.string.systemui_vdsafe_removing,
                Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok;
            try {
                if (enable) {
                    HomeConfig.setNavEmbedEnabled(app, true);
                    ok = SystemUiPluginInstaller.ensurePatched(app, "nav-embed");
                    if (!ok) HomeConfig.setNavEmbedEnabled(app, false);
                } else {
                    HomeConfig.setNavEmbedEnabled(app, false);
                    ok = !SystemUiPluginInstaller.isNeeded(app)
                            || SystemUiPluginInstaller.restore(app);
                    if (!ok) HomeConfig.setNavEmbedEnabled(app, true);
                }
            } catch (Throwable t) {
                LogStore.add(app, "nav embed toggle failed: " + t);
                ok = false;
                HomeConfig.setNavEmbedEnabled(app, !enable);
            }
            final boolean success = ok;
            new Handler(Looper.getMainLooper()).post(() -> {
                sysUiBusy = false;
                if (!isAdded()) return;
                binding = true;
                if (switchNavEmbed != null) {
                    switchNavEmbed.setChecked(success ? enable
                            : HomeConfig.navEmbedEnabled(requireContext()));
                }
                binding = false;
                if (success) {
                    Toast.makeText(requireContext(),
                            enable ? R.string.systemui_vdsafe_enabled
                                    : R.string.systemui_vdsafe_disabled,
                            Toast.LENGTH_SHORT).show();
                } else {
                    String message = getString(R.string.systemui_vdsafe_failed);
                    String detail = SystemUiPluginInstaller.lastMessage();
                    if (detail != null && !detail.isEmpty()) message += "\n\n" + detail;
                    FlymeDialog.showMessage(requireContext(),
                            getString(R.string.nav_embed_title),
                            message, getString(R.string.ok), null);
                }
            });
        }, "nav-embed-plugin").start();
    }

    private void updateFromPrefs() {
        if (!isAdded() || themeGroup == null) return;
        Context c = requireContext();
        binding = true;
        themeGroup.check(themeButton(Prefs.themeMode(c)));
        switchFastWidgetResponse.setChecked(Prefs.fastWidgetResponse(c));
        switchScreenshotButton.setChecked(Prefs.screenshotButton(c));
        switchTaskButton.setChecked(Prefs.taskButton(c));
        switchClimate.setChecked(Prefs.climateUiVisible(c));
        switchScenarios.setChecked(Prefs.scenariosVisible(c));
        if (switchNavEmbed != null && !sysUiBusy) {
            switchNavEmbed.setChecked(HomeConfig.navEmbedEnabled(c));
        }
        if (switchPhoneMirror != null) switchPhoneMirror.setChecked(Prefs.phoneMirror(c));
        if (switchPhoneClipboard != null) switchPhoneClipboard.setChecked(Prefs.phoneClipboard(c));
        updateNavAppRow(navAppButton);
        binding = false;
    }

    private int themeButton(int mode) {
        if (mode == 1) return R.id.themeLight;
        if (mode == 2) return R.id.themeDark;
        return R.id.themeSystem;
    }

    private void setStockCardsHidden(Context context, boolean hidden) {
        Toast.makeText(context, StockLauncherCards.setHidden(context, hidden), Toast.LENGTH_SHORT)
                .show();
    }

    @Override
    public void onResume() {
        super.onResume();
        Prefs.get(requireContext()).registerOnSharedPreferenceChangeListener(prefListener);
        updateFromPrefs();
    }

    @Override
    public void onPause() {
        Prefs.get(requireContext()).unregisterOnSharedPreferenceChangeListener(prefListener);
        super.onPause();
    }
}
