package com.ex2tools.phone;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.snackbar.Snackbar;

public final class SettingsFragment extends Fragment {

    private TextView status;
    private EditText host;
    private View guardCard;
    private TextView guardNotify;
    private TextView guardListener;
    private TextView guardBattery;
    private View fixNotify;
    private View fixListener;
    private View fixBattery;
    private TextView notifyFilterSummary;
    private NsdManager nsd;
    private NsdManager.DiscoveryListener discovery;

    private final BroadcastReceiver statusRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;
            applyStatus(intent.getStringExtra(PhoneRelayService.EXTRA_STATUS));
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        constrainContentWidth(view);
        status = view.findViewById(R.id.status);
        host = view.findViewById(R.id.host);
        guardCard = view.findViewById(R.id.guardCard);
        guardNotify = view.findViewById(R.id.guardNotify);
        guardListener = view.findViewById(R.id.guardListener);
        guardBattery = view.findViewById(R.id.guardBattery);
        fixNotify = view.findViewById(R.id.fixNotify);
        fixListener = view.findViewById(R.id.fixListener);
        fixBattery = view.findViewById(R.id.fixBattery);
        notifyFilterSummary = view.findViewById(R.id.notifyFilterSummary);

        host.setText(PhonePrefs.host(requireContext()));
        view.findViewById(R.id.notifyFilterRow).setOnClickListener(v ->
                startActivity(new Intent(requireContext(), NotifyFilterActivity.class)));
        refreshNotifyFilter();

        view.findViewById(R.id.discover).setOnClickListener(v -> startDiscover());
        view.findViewById(R.id.connect).setOnClickListener(v -> connectNow());
        view.findViewById(R.id.disconnect).setOnClickListener(v -> {
            PhonePrefs.setEnabled(requireContext(), false);
            PhoneRelayService.stop(requireContext());
            status.setText(R.string.status_idle);
        });
        view.findViewById(R.id.fixNotify).setOnClickListener(v -> requestNotify());
        view.findViewById(R.id.guardNotifyRow).setOnClickListener(v -> requestNotify());
        view.findViewById(R.id.fixListener).setOnClickListener(v ->
                startActivity(PhoneGuards.listenerIntent()));
        view.findViewById(R.id.guardListenerRow).setOnClickListener(v ->
                startActivity(PhoneGuards.listenerIntent()));
        view.findViewById(R.id.fixBattery).setOnClickListener(v -> openBattery());
        view.findViewById(R.id.guardBatteryRow).setOnClickListener(v -> openBattery());
        view.findViewById(R.id.openAutostart).setOnClickListener(v ->
                startActivity(PhoneGuards.appDetails(requireContext())));

        refreshGuards();
        ensureRuntimePerms();
        if (PhonePrefs.enabled(requireContext())) {
            PhoneRelayService.start(requireContext());
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        IntentFilter f = new IntentFilter(PhoneRelayService.ACTION_STATUS);
        ContextCompat.registerReceiver(requireContext(), statusRx, f,
                ContextCompat.RECEIVER_NOT_EXPORTED);
        refreshGuards();
        refreshNotifyFilter();
        if (PhonePrefs.enabled(requireContext()) && status != null) {
            status.setText(getString(R.string.status_online, PhonePrefs.host(requireContext())));
        }
    }

    @Override
    public void onPause() {
        try {
            requireContext().unregisterReceiver(statusRx);
        } catch (Throwable ignored) {
        }
        stopDiscover();
        super.onPause();
    }

    void onHostPermissionResult() {
        refreshGuards();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        refreshGuards();
    }

    private void connectNow() {
        refreshGuards();
        if (!PhoneGuards.listenerEnabled(requireContext())) {
            showMessage(R.string.listener_off);
            startActivity(PhoneGuards.listenerIntent());
            return;
        }
        if (!PhoneGuards.notificationsAllowed(requireContext())) {
            showMessage(R.string.guard_need_notify);
            requestNotify();
            return;
        }
        if (!PhoneGuards.batteryUnrestricted(requireContext())) {
            showMessage(R.string.guard_need_battery);
            openBattery();
            return;
        }
        String h = host.getText() != null ? host.getText().toString().trim() : "";
        if (h.isEmpty()) {
            showMessage(R.string.found_none);
            return;
        }
        PhonePrefs.setHost(requireContext(), h);
        PhonePrefs.setEnabled(requireContext(), true);
        status.setText(R.string.status_connecting);
        PhoneRelayService.start(requireContext());
    }

    private void applyStatus(String s) {
        if (s == null || status == null) return;
        if (s.startsWith("online:")) {
            status.setText(getString(R.string.status_online, s.substring(7)));
        } else if (s.startsWith("error:")) {
            status.setText(getString(R.string.status_error, s.substring(6)));
        } else if ("connecting".equals(s)) {
            status.setText(R.string.status_connecting);
        } else if (!"clip:in".equals(s) && !"journal:in".equals(s)) {
            status.setText(R.string.status_idle);
        }
    }

    private void refreshNotifyFilter() {
        if (notifyFilterSummary == null || !isAdded()) return;
        int blocked = PhonePrefs.blockedNotifyCount(requireContext());
        if (blocked <= 0) {
            notifyFilterSummary.setText(R.string.notify_filter_all_on);
        } else {
            notifyFilterSummary.setText(getString(R.string.notify_filter_blocked, blocked));
        }
    }

    private void refreshGuards() {
        if (!isAdded()) return;
        boolean notifyOk = PhoneGuards.notificationsAllowed(requireContext());
        boolean listenerOk = PhoneGuards.listenerEnabled(requireContext());
        boolean batteryOk = PhoneGuards.batteryUnrestricted(requireContext());
        paintGuard(guardNotify, notifyOk);
        paintGuard(guardListener, listenerOk);
        paintGuard(guardBattery, batteryOk);
        if (fixNotify != null) fixNotify.setVisibility(notifyOk ? View.GONE : View.VISIBLE);
        if (fixListener != null) fixListener.setVisibility(listenerOk ? View.GONE : View.VISIBLE);
        if (fixBattery != null) fixBattery.setVisibility(batteryOk ? View.GONE : View.VISIBLE);
        if (guardCard != null) {
            guardCard.setVisibility(notifyOk && listenerOk && batteryOk ? View.GONE : View.VISIBLE);
        }
    }

    private void paintGuard(TextView view, boolean ok) {
        if (view == null) return;
        view.setText(ok ? R.string.guard_ok : R.string.guard_need);
        view.setTextColor(themeColor(ok
                ? com.google.android.material.R.attr.colorOnSurfaceVariant
                : androidx.appcompat.R.attr.colorError));
    }

    private int themeColor(int attr) {
        TypedValue value = new TypedValue();
        requireContext().getTheme().resolveAttribute(attr, value, true);
        return value.data;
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

    private void requestNotify() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 12);
        }
    }

    private void openBattery() {
        try {
            startActivity(PhoneGuards.batteryIntent(requireContext()));
        } catch (Throwable t) {
            startActivity(PhoneGuards.appDetails(requireContext()));
        }
    }

    private void ensureRuntimePerms() {
        if (!PhoneGuards.notificationsAllowed(requireContext())) requestNotify();
    }

    private void startDiscover() {
        stopDiscover();
        status.setText(R.string.status_connecting);
        nsd = (NsdManager) requireContext().getSystemService(Context.NSD_SERVICE);
        if (nsd == null) {
            showMessage(R.string.found_none);
            return;
        }
        discovery = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String serviceType, int errorCode) {
                if (getActivity() != null) {
                    getActivity().runOnUiThread(() -> showMessage(R.string.found_none));
                }
            }
            @Override public void onStopDiscoveryFailed(String serviceType, int errorCode) { }
            @Override public void onDiscoveryStarted(String serviceType) { }
            @Override public void onDiscoveryStopped(String serviceType) { }
            @Override public void onServiceFound(NsdServiceInfo serviceInfo) {
                if (serviceInfo == null) return;
                String type = serviceInfo.getServiceType();
                if (type == null || !type.contains("ex2-notify")) return;
                nsd.resolveService(serviceInfo, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) { }
                    @Override public void onServiceResolved(NsdServiceInfo info) {
                        if (info.getHost() == null || getActivity() == null) return;
                        String ip = info.getHost().getHostAddress();
                        getActivity().runOnUiThread(() -> {
                            if (!isAdded()) return;
                            host.setText(ip);
                            PhonePrefs.setHost(requireContext(), ip);
                            status.setText(getString(R.string.found, ip));
                            stopDiscover();
                        });
                    }
                });
            }
            @Override public void onServiceLost(NsdServiceInfo serviceInfo) { }
        };
        nsd.discoverServices(RelayProtocol.NSD_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery);
    }

    private void stopDiscover() {
        if (nsd != null && discovery != null) {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (Throwable ignored) {
            }
        }
        discovery = null;
    }
}
