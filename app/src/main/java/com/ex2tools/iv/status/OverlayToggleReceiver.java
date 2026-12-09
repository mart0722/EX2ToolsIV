package com.ex2tools.iv.status;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.widgets.OverlayWidgetService;

/** Toggles pinned overlay widgets from the status bar icon. */
public final class OverlayToggleReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        boolean hidden = !Prefs.overlayPinnedHidden(context);
        Prefs.setOverlayPinnedHidden(context, hidden);
        LogStore.add(context, "overlay pinned hidden=" + hidden);
        OverlayWidgetService.requestUpdate(context);
        StatusIconService.refresh(context);
    }
}
