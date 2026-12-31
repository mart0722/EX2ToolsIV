package com.ex2tools.phone;

import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigationrail.NavigationRailView;

public final class MainActivity extends AppCompatActivity {

    private MaterialToolbar toolbar;
    private BottomNavigationView navBar;
    private NavigationRailView navRail;
    private int currentNav = R.id.nav_clip;
    private boolean showingSettings;
    private boolean updatingNav;
    private boolean rail;
    private OnBackPressedCallback settingsBack;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        toolbar = findViewById(R.id.toolbar);
        navBar = findViewById(R.id.navBar);
        navRail = findViewById(R.id.navRail);
        rail = getResources().getConfiguration().screenWidthDp >= 600;
        applyNavChrome(false);
        navBar.setOnItemSelectedListener(item -> {
            showSection(item.getItemId());
            return true;
        });
        navRail.setOnItemSelectedListener(item -> {
            showSection(item.getItemId());
            return true;
        });
        toolbar.setOnMenuItemClickListener(this::onToolbarItem);
        toolbar.setNavigationOnClickListener(v -> closeSettings());
        settingsBack = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                closeSettings();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, settingsBack);
        if (savedInstanceState != null) {
            currentNav = savedInstanceState.getInt("nav", R.id.nav_clip);
            showingSettings = savedInstanceState.getBoolean("settings", false);
            if (currentNav != R.id.nav_clip && currentNav != R.id.nav_trips
                    && currentNav != R.id.nav_charges) {
                currentNav = R.id.nav_clip;
            }
        }
        if (showingSettings) {
            openSettings();
        } else {
            navBar.setSelectedItemId(currentNav);
            navRail.setSelectedItemId(currentNav);
            showSection(currentNav);
        }
        if (PhonePrefs.enabled(this)) {
            PhoneRelayService.start(this);
        }
        if (!PhoneGuards.notificationsAllowed(this)
                && android.os.Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 12);
        }
    }

    @Override
    protected void onSaveInstanceState(@Nullable Bundle outState) {
        super.onSaveInstanceState(outState);
        if (outState != null) {
            outState.putInt("nav", currentNav);
            outState.putBoolean("settings", showingSettings);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Fragment f = getSupportFragmentManager().findFragmentById(R.id.host);
        if (f instanceof SettingsFragment) {
            ((SettingsFragment) f).onHostPermissionResult();
        }
    }

    private boolean onToolbarItem(MenuItem item) {
        if (item.getItemId() == R.id.action_settings) {
            openSettings();
            return true;
        }
        return false;
    }

    private void showSection(int id) {
        if (updatingNav) return;
        updatingNav = true;
        try {
            showingSettings = false;
            currentNav = id;
            Fragment fragment;
            int title;
            if (id == R.id.nav_trips) {
                fragment = JournalFragment.trips();
                title = R.string.nav_trips;
            } else if (id == R.id.nav_charges) {
                fragment = JournalFragment.charges();
                title = R.string.nav_charges;
            } else {
                fragment = new ClipboardFragment();
                title = R.string.title_clip;
                currentNav = R.id.nav_clip;
            }
            applyNavChrome(false);
            toolbar.setTitle(title);
            getSupportFragmentManager()
                    .beginTransaction()
                    .replace(R.id.host, fragment)
                    .commit();
            if (navBar.getSelectedItemId() != currentNav) navBar.setSelectedItemId(currentNav);
            if (navRail.getSelectedItemId() != currentNav) navRail.setSelectedItemId(currentNav);
        } finally {
            updatingNav = false;
        }
    }

    private void openSettings() {
        showingSettings = true;
        settingsBack.setEnabled(true);
        applyNavChrome(true);
        toolbar.setTitle(R.string.nav_settings);
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.host, new SettingsFragment())
                .commit();
    }

    private void closeSettings() {
        showingSettings = false;
        settingsBack.setEnabled(false);
        showSection(currentNav);
    }

    private void applyNavChrome(boolean settings) {
        navRail.setVisibility(!settings && rail ? View.VISIBLE : View.GONE);
        navBar.setVisibility(!settings && !rail ? View.VISIBLE : View.GONE);
        toolbar.getMenu().clear();
        if (settings) {
            toolbar.setNavigationIcon(R.drawable.ic_back);
        } else {
            toolbar.setNavigationIcon(null);
            toolbar.inflateMenu(R.menu.toolbar_main);
        }
        tintToolbarIcons();
    }

    private void tintToolbarIcons() {
        int color = themeColor(com.google.android.material.R.attr.colorOnSurface);
        Drawable nav = toolbar.getNavigationIcon();
        if (nav != null) {
            nav.mutate().setTint(color);
        }
        Menu menu = toolbar.getMenu();
        for (int i = 0; i < menu.size(); i++) {
            Drawable icon = menu.getItem(i).getIcon();
            if (icon != null) icon.mutate().setTint(color);
        }
        toolbar.setNavigationIconTint(color);
    }

    private int themeColor(int attr) {
        TypedValue value = new TypedValue();
        getTheme().resolveAttribute(attr, value, true);
        return value.data;
    }
}
