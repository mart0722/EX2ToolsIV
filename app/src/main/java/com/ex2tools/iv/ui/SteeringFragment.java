package com.ex2tools.iv.ui;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.ex2tools.iv.Actions;
import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.MainActivity;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.R;
import com.ex2tools.iv.apps.SteeringPatch;
import com.ex2tools.iv.media.MediaBridgeService;
import com.ex2tools.iv.media.MediaControlService;
import com.ex2tools.iv.service.MicToastSuppressor;
import com.ex2tools.iv.voice.SteeringButton;
import com.ex2tools.iv.voice.SteeringKeysService;
import com.ex2tools.iv.voice.VoiceCalls;
import com.ex2tools.iv.voice.VoiceService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SteeringFragment extends Fragment {
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable retry = this::refreshState;
    private boolean reading;
    private boolean refreshRequested;
    private boolean changing;
    private boolean started;
    private SteeringPatch.State lastState;
    private static final int REQ_MIC = 7100;
    private FlymeSwitchRow voiceEnable;
    private FlymeSwitchRow voiceWake;
    private FlymeSwitchRow voiceMicKey;
    private FlymeSwitchRow voiceOverlay;
    private TextView voiceStatus;
    private TextView voiceLast;
    private boolean pendingVoiceStart;
    private boolean pendingVoiceTest;
    private final Runnable voiceTick = new Runnable() {
        @Override public void run() {
            updateVoiceState();
            main.postDelayed(this, 500L);
        }
    };

    private final BroadcastReceiver updates = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (Actions.APPS_REFRESH.equals(intent.getAction())
                    || (intent.getData() != null
                    && SteeringPatch.PACKAGE.equals(intent.getData().getSchemeSpecificPart()))) {
                refreshState();
            }
        }
    };

    public SteeringFragment() {
        super(R.layout.fragment_steering);
    }

    @Override public void onViewCreated(@NonNull View view, @Nullable Bundle state) {
        super.onViewCreated(view, state);
        view.findViewById(R.id.steeringClimate).setEnabled(false);
        view.findViewById(R.id.steeringInstallPatch).setOnClickListener(v -> confirmChange(true));
        view.findViewById(R.id.steeringRestoreOriginal).setOnClickListener(v -> confirmChange(false));
        bindAssignments(view.findViewById(R.id.steeringAssignments));

        FlymeSwitchRow media = view.findViewById(R.id.steeringMediaBridge);
        media.setChecked(Prefs.mediaBridge(requireContext()));
        media.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setMediaBridge(requireContext(), checked);
            MediaBridgeService.sync(requireContext());
            Toast.makeText(requireContext(), checked ? R.string.media_bridge_running
                    : R.string.media_bridge_title, Toast.LENGTH_SHORT).show();
        });

        FlymeSwitchRow pauseDoor = view.findViewById(R.id.steeringPauseDoor);
        pauseDoor.setChecked(Prefs.pauseOnDriverDoor(requireContext()));
        pauseDoor.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setPauseOnDriverDoor(requireContext(), checked);
            MediaControlService.sync(requireContext());
        });

        FlymeSwitchRow hideMicToast = view.findViewById(R.id.steeringHideMicToast);
        hideMicToast.setChecked(Prefs.hideMicToast(requireContext()));
        hideMicToast.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setHideMicToast(requireContext(), checked);
            MicToastSuppressor.apply(requireContext());
        });

        bindVoice(view);
    }

    private void bindVoice(View view) {
        Context c = requireContext();
        voiceEnable = view.findViewById(R.id.voiceEnable);
        voiceWake = view.findViewById(R.id.voiceWake);
        voiceMicKey = view.findViewById(R.id.voiceMicKey);
        voiceOverlay = view.findViewById(R.id.voiceOverlay);
        voiceStatus = view.findViewById(R.id.voiceStatus);
        voiceLast = view.findViewById(R.id.voiceLast);

        voiceEnable.setChecked(Prefs.voiceEnabled(c));
        voiceEnable.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setVoiceEnabled(c, checked);
            if (!checked) {
                VoiceService.stop(c);
                updateVoiceState();
                return;
            }
            VoiceCalls.ensurePermissions(c);
            if (!hasMic(c)) {
                pendingVoiceStart = true;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            } else {
                VoiceService.start(c);
            }
            updateVoiceState();
        });

        voiceWake.setChecked(Prefs.voiceWake(c));
        voiceWake.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setVoiceWake(c, checked);
            VoiceService.sync(c);
        });

        voiceMicKey.setChecked(Prefs.voiceMicKey(c));
        voiceMicKey.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setVoiceMicKey(c, checked);
            VoiceService.sync(c);
        });

        voiceOverlay.setChecked(Prefs.voiceOverlay(c));
        voiceOverlay.setOnCheckedChangeListener((b, checked) -> Prefs.setVoiceOverlay(c, checked));

        view.findViewById(R.id.voiceTest).setOnClickListener(v -> {
            if (!Prefs.voiceEnabled(c)) {
                voiceEnable.setChecked(true);
                return;
            }
            if (!hasMic(c)) {
                pendingVoiceTest = true;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
                return;
            }
            VoiceService.listen(c);
            updateVoiceState();
        });

        view.findViewById(R.id.voicePermissions).setOnClickListener(v -> {
            VoiceCalls.ensurePermissions(c);
            if (!hasMic(c)) {
                pendingVoiceStart = true;
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            } else if (!Settings.canDrawOverlays(c)) {
                Toast.makeText(c, R.string.voice_permission_overlay, Toast.LENGTH_LONG).show();
                if (requireActivity() instanceof MainActivity) {
                    ((MainActivity) requireActivity()).openOverlaySettings();
                }
            } else {
                Toast.makeText(c, R.string.voice_permissions_ok, Toast.LENGTH_SHORT).show();
            }
        });

        view.findViewById(R.id.voiceCommandsInfo).setOnClickListener(v -> VoiceCommandsDialog.show(c));
        view.findViewById(R.id.voiceCustomCommands).setOnClickListener(v -> CustomCommandsDialog.show(c));
        updateVoiceState();
    }

    private boolean hasMic(Context c) {
        return ContextCompat.checkSelfPermission(c, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void updateVoiceState() {
        if (!isAdded() || voiceStatus == null) return;
        Context c = requireContext();
        boolean enabled = Prefs.voiceEnabled(c);
        if (!enabled) {
            voiceStatus.setText(R.string.voice_status_disabled);
        } else {
            String state = VoiceService.state();
            switch (state) {
                case "unpacking":
                    voiceStatus.setText(R.string.voice_model_unpack);
                    break;
                case "loading":
                    voiceStatus.setText(R.string.voice_model_loading);
                    break;
                case "ready":
                    voiceStatus.setText(Prefs.voiceWake(c)
                            ? R.string.voice_wake_listening : R.string.voice_model_ready);
                    break;
                case "wake":
                    voiceStatus.setText(R.string.voice_wake_listening);
                    break;
                case "command":
                    voiceStatus.setText(R.string.voice_command_listening);
                    break;
                case "mic_denied":
                    voiceStatus.setText(R.string.voice_permission_mic);
                    break;
                case "error":
                    voiceStatus.setText(R.string.voice_model_error);
                    break;
                default:
                    voiceStatus.setText(VoiceService.isRunning()
                            ? R.string.voice_model_loading : R.string.voice_status_disabled);
                    break;
            }
        }
        String text = VoiceService.lastText();
        voiceLast.setText(text == null || text.isEmpty() ? ""
                : getString(R.string.voice_last_fmt, text));
    }

    @Override public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                                   @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC || !isAdded()) return;
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (!granted) {
            pendingVoiceStart = false;
            pendingVoiceTest = false;
            Toast.makeText(requireContext(), R.string.voice_permission_mic, Toast.LENGTH_LONG).show();
            voiceEnable.setChecked(false);
            return;
        }
        if (pendingVoiceStart) {
            pendingVoiceStart = false;
            VoiceService.start(requireContext());
        }
        if (pendingVoiceTest) {
            pendingVoiceTest = false;
            VoiceService.listen(requireContext());
        }
        updateVoiceState();
    }

    private void bindAssignments(LinearLayout list) {
        Context context = list.getContext();
        LayoutInflater inflater = LayoutInflater.from(context);
        SteeringButton.Action[] actions = SteeringButton.Action.values();
        CharSequence[] labels = new CharSequence[actions.length];
        for (int i = 0; i < actions.length; i++) labels[i] = context.getText(actions[i].label);

        for (SteeringButton button : SteeringButton.values()) {
            View row = inflater.inflate(R.layout.row_steering_assignment, list, false);
            TextView title = row.findViewById(R.id.steeringButtonLabel);
            TextView assignment = row.findViewById(R.id.steeringActionLabel);
            title.setText(button.label);
            assignment.setText(button.action(context).label);
            FlymePress.bind(row);
            row.setOnClickListener(v -> new FlymeDialogBuilder(context)
                    .setTitle(button.label)
                    .setSingleChoiceItems(labels, button.action(context).ordinal(), (dialog, index) -> {
                        SteeringButton.Action action = actions[index];
                        button.setAction(context, action);
                        assignment.setText(action.label);
                        dialog.dismiss();
                    })
                    .setNegativeButton(R.string.confirm_cancel, null)
                    .show());
            list.addView(row);
        }
    }

    @Override public void onStart() {
        super.onStart();
        started = true;
        IntentFilter filter = new IntentFilter(Actions.APPS_REFRESH);
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addDataScheme("package");
        ContextCompat.registerReceiver(requireContext(), updates, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
        refreshState();
        main.post(voiceTick);
    }

    @Override public void onStop() {
        started = false;
        main.removeCallbacks(retry);
        main.removeCallbacks(voiceTick);
        requireContext().unregisterReceiver(updates);
        super.onStop();
    }

    private void refreshState() {
        View view = getView();
        if (!started || view == null || changing) return;
        if (reading) {
            refreshRequested = true;
            return;
        }
        main.removeCallbacks(retry);
        refreshRequested = false;
        reading = true;
        Context app = requireContext().getApplicationContext();
        WORKER.execute(() -> {
            SteeringPatch.State state = SteeringPatch.readState(app);
            main.post(() -> {
                reading = false;
                if (!started || changing) return;
                if (refreshRequested || getView() != view) {
                    refreshState();
                    return;
                }
                render(view, state);
                String failure = SteeringPatch.takeFailure();
                if (failure != null && !failure.isEmpty()) showPatchError(failure);
                if (state.busy()) main.postDelayed(retry, 1000L);
            });
        });
    }

    private void render(View view, SteeringPatch.State state) {
        lastState = state;
        TextView status = view.findViewById(R.id.steeringPatchStatus);
        status.setText(state.message());
        FlymePress.setEnabled(view.findViewById(R.id.steeringInstallPatch), state.canInstall());
        FlymePress.setEnabled(view.findViewById(R.id.steeringRestoreOriginal), state.canRestore());

        Context c = view.getContext();
        FlymeSwitchRow toggle = view.findViewById(R.id.steeringClimate);
        boolean enabled = Prefs.steeringClimate(c);
        toggle.setOnCheckedChangeListener(null);
        toggle.setChecked(enabled);
        toggle.setEnabled(!state.busy() && (state.patched() || enabled));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            Prefs.setSteeringClimate(c, checked);
            SteeringKeysService.sync(c);
            toggle.setEnabled(state.patched() || checked);
        });
    }

    private void confirmChange(boolean install) {
        Context c = requireContext();
        String action = getString(install ? R.string.steering_patch_install : R.string.steering_patch_restore);
        boolean unknown = install && lastState != null
                && lastState.message() == R.string.steering_patch_unknown;
        int confirm = unknown ? R.string.steering_patch_confirm_unknown
                : (install ? R.string.steering_patch_confirm_install
                : R.string.steering_patch_confirm_restore);
        FlymeDialog.showConfirm(c, action, getString(confirm),
                action, getString(R.string.confirm_cancel), () -> changePatch(install));
    }

    private void showPatchError(String reason) {
        Context ui = getContext();
        if (!started || ui == null) {
            SteeringPatch.rememberFailure(reason);
            return;
        }
        FlymeDialog.showConfirmLeft(ui, getString(R.string.steering_patch_failed),
                reason, getString(R.string.ok), null, null);
    }

    private void changePatch(boolean install) {
        View view = getView();
        if (view == null || changing) return;
        changing = true;
        render(view, new SteeringPatch.State(R.string.steering_patch_busy, false, false, false));
        Context app = view.getContext().getApplicationContext();
        WORKER.execute(() -> {
            try {
                SteeringPatch.change(app, install);
            } catch (Exception e) {
                String reason = SteeringPatch.describeFailure(app, e);
                LogStore.add(app, "steering patch " + (install ? "install" : "restore")
                        + ": " + e + " | " + reason);
                main.post(() -> showPatchError(reason));
            } finally {
                main.post(() -> {
                    changing = false;
                    refreshState();
                });
            }
        });
    }
}
