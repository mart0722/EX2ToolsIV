package com.ex2tools.phone;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public final class NotifyFilterActivity extends AppCompatActivity {

    private final List<AppItem> apps = new ArrayList<>();
    private LinearLayout list;
    private String query = "";

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_notify_filter);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        android.graphics.drawable.Drawable nav = toolbar.getNavigationIcon();
        if (nav != null) {
            android.util.TypedValue value = new android.util.TypedValue();
            getTheme().resolveAttribute(com.google.android.material.R.attr.colorOnSurface, value, true);
            nav.mutate().setTint(value.data);
            toolbar.setNavigationIconTint(value.data);
        }
        list = findViewById(R.id.appList);
        constrainContentWidth();
        loadApps();
        TextInputEditText search = findViewById(R.id.search);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s == null ? "" : s.toString().trim().toLowerCase(Locale.getDefault());
                bind();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        findViewById(R.id.allowAll).setOnClickListener(v -> setAll(true));
        findViewById(R.id.blockAll).setOnClickListener(v -> setAll(false));
        bind();
    }

    private void loadApps() {
        apps.clear();
        PackageManager pm = getPackageManager();
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> found = pm.queryIntentActivities(launch, 0);
        for (ResolveInfo info : found) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            if (pkg == null || "com.ex2tools.phone".equals(pkg)) continue;
            boolean known = false;
            for (AppItem item : apps) {
                if (pkg.equals(item.pkg)) {
                    known = true;
                    break;
                }
            }
            if (known) continue;
            CharSequence label = info.loadLabel(pm);
            Drawable icon = info.loadIcon(pm);
            apps.add(new AppItem(pkg, label == null ? pkg : label.toString(), icon));
        }
        Collections.sort(apps, (a, b) -> a.label.compareToIgnoreCase(b.label));
    }

    private void bind() {
        list.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (AppItem app : apps) {
            if (!query.isEmpty()
                    && !app.label.toLowerCase(Locale.getDefault()).contains(query)
                    && !app.pkg.toLowerCase(Locale.US).contains(query)) {
                continue;
            }
            View row = inflater.inflate(R.layout.item_notify_app, list, false);
            ((ImageView) row.findViewById(R.id.appIcon)).setImageDrawable(app.icon);
            ((TextView) row.findViewById(R.id.appName)).setText(app.label);
            MaterialSwitch sw = row.findViewById(R.id.appSwitch);
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(PhonePrefs.notifyAllowed(this, app.pkg));
            sw.setOnCheckedChangeListener((b, checked) ->
                    PhonePrefs.setNotifyAllowed(this, app.pkg, checked));
            row.setOnClickListener(v -> sw.toggle());
            list.addView(row);
        }
    }

    private void setAll(boolean allowed) {
        for (AppItem app : apps) {
            PhonePrefs.setNotifyAllowed(this, app.pkg, allowed);
        }
        bind();
    }

    private void constrainContentWidth() {
        if (getResources().getConfiguration().screenWidthDp < 840) return;
        View content = findViewById(R.id.content);
        if (content == null) return;
        ViewGroup.LayoutParams lp = content.getLayoutParams();
        lp.width = getResources().getDimensionPixelSize(R.dimen.content_max_width);
        content.setLayoutParams(lp);
    }

    private static final class AppItem {
        final String pkg;
        final String label;
        final Drawable icon;

        AppItem(String pkg, String label, Drawable icon) {
            this.pkg = pkg;
            this.label = label;
            this.icon = icon;
        }
    }
}
