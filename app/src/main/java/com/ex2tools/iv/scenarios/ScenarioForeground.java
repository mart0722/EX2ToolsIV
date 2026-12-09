package com.ex2tools.iv.scenarios;

import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;

import java.util.List;

/** Текущее foreground-приложение. */
public final class ScenarioForeground {

    private ScenarioForeground() {
    }

    public static String foregroundPackage(Context c) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return null;
        try {
            List<ActivityManager.RunningTaskInfo> tasks = am.getRunningTasks(1);
            if (tasks == null || tasks.isEmpty()) return null;
            ActivityManager.RunningTaskInfo task = tasks.get(0);
            if (task == null) return null;
            ComponentName top = task.topActivity;
            return top == null ? null : top.getPackageName();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
