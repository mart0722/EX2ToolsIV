package com.ex2tools.phone;

import android.content.ClipData;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.snackbar.Snackbar;

public final class ShareRouteActivity extends AppCompatActivity {

    private final Handler main = new Handler(Looper.getMainLooper());
    private String routeUrl;
    private TextView status;
    private View sendButton;
    private View settingsButton;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_share_route);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        status = findViewById(R.id.routeStatus);
        sendButton = findViewById(R.id.sendRoute);
        settingsButton = findViewById(R.id.openSettings);
        TextView summary = findViewById(R.id.routeSummary);
        constrainContentWidth();

        routeUrl = YandexRoute.extract(sharedText(getIntent()));
        if (routeUrl == null) {
            summary.setText(R.string.share_route_missing);
            status.setText(R.string.share_route_missing_note);
            sendButton.setVisibility(View.GONE);
            return;
        }
        summary.setText(YandexRoute.summary(routeUrl));
        sendButton.setOnClickListener(v -> sendNow());
        settingsButton.setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class));
            finish();
        });
        refreshReady();
        if (canSend()) sendNow();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        recreate();
    }

    private void refreshReady() {
        if (canSend()) {
            status.setText(R.string.share_route_ready);
            settingsButton.setVisibility(View.GONE);
            sendButton.setEnabled(true);
        } else {
            status.setText(R.string.share_route_need_link);
            settingsButton.setVisibility(View.VISIBLE);
            sendButton.setEnabled(false);
        }
    }

    private void sendNow() {
        if (routeUrl == null || !canSend()) {
            refreshReady();
            return;
        }
        sendButton.setEnabled(false);
        status.setText(R.string.share_route_sending);
        PhoneRelayService.sendRoute(this, routeUrl);
        status.setText(R.string.share_route_sent);
        Snackbar.make(findViewById(R.id.root), R.string.share_route_sent, Snackbar.LENGTH_SHORT).show();
        main.postDelayed(this::finish, 900L);
    }

    private boolean canSend() {
        String host = PhonePrefs.host(this);
        return host != null && !host.isEmpty();
    }

    private void constrainContentWidth() {
        if (getResources().getConfiguration().screenWidthDp < 840) return;
        View content = findViewById(R.id.content);
        if (content == null) return;
        android.view.ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        content.setLayoutParams(lp);
    }

    private static String sharedText(Intent intent) {
        if (intent == null) return null;
        String extra = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (extra != null && !extra.trim().isEmpty()) return extra;
        ClipData clip = intent.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            CharSequence cs = clip.getItemAt(0).getText();
            if (cs == null) cs = clip.getItemAt(0).getUri() != null
                    ? clip.getItemAt(0).getUri().toString() : null;
            if (cs != null && cs.length() > 0) return cs.toString();
        }
        if (intent.getData() != null) return intent.getData().toString();
        return extra;
    }
}
