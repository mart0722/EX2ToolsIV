package com.ex2tools.iv.widgets;

import android.content.Context;
import android.widget.RemoteViews;

public final class CpuWidgetProvider extends BaseWidgetProvider {

    @Override
    protected RemoteViews build(Context context) {
        return WidgetsRenderer.cpu(context, CpuTelemetry.latest());
    }
}
