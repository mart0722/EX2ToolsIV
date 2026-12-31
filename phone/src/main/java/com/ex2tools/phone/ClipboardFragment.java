package com.ex2tools.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.snackbar.Snackbar;

public final class ClipboardFragment extends Fragment {

    private CompoundButton clipSwitch;
    private EditText clipText;

    private final BroadcastReceiver statusRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            if ("clip:in".equals(intent.getStringExtra(PhoneRelayService.EXTRA_STATUS))) {
                showMessage(R.string.clip_received);
            }
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_clip, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        constrainContentWidth(view);
        clipSwitch = view.findViewById(R.id.clipSwitch);
        clipText = view.findViewById(R.id.clipText);
        clipSwitch.setChecked(PhonePrefs.clipboard(requireContext()));
        clipSwitch.setOnCheckedChangeListener((b, checked) ->
                PhonePrefs.setClipboard(requireContext(), checked));
        view.findViewById(R.id.sendClip).setOnClickListener(v -> sendClipToGu());
        if (clipText != null) {
            clipText.setOnEditorActionListener((v, actionId, event) -> {
                sendClipToGu();
                return true;
            });
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(PhoneRelayService.ACTION_STATUS);
        ContextCompat.registerReceiver(requireContext(), statusRx, f,
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onPause() {
        try {
            requireContext().unregisterReceiver(statusRx);
        } catch (Throwable ignored) {
        }
        super.onPause();
    }

    private void sendClipToGu() {
        if (!PhonePrefs.clipboard(requireContext())) {
            showMessage(R.string.clip_disabled);
            return;
        }
        if (!PhonePrefs.enabled(requireContext())) {
            showMessage(R.string.clip_need_link);
            return;
        }
        String text = clipText != null && clipText.getText() != null
                ? clipText.getText().toString().trim() : "";
        if (text.isEmpty()) {
            showMessage(R.string.clip_empty);
            return;
        }
        PhoneRelayService.sendClip(requireContext(), text);
        showMessage(R.string.clip_sent);
    }

    private void constrainContentWidth(View view) {
        if (getResources().getConfiguration().screenWidthDp < 840) return;
        View content = view.findViewById(R.id.content);
        if (content == null) return;
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        content.setLayoutParams(lp);
    }

    private void showMessage(int resId) {
        View root = requireActivity().findViewById(R.id.root);
        if (root != null) {
            Snackbar.make(root, resId, Snackbar.LENGTH_SHORT).show();
        }
    }
}
