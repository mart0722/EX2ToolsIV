package com.ex2tools.iv.scenarios;

import android.content.Context;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Контекст одного запуска сценария: локальные переменные и защита от зацикливания. */
public final class ScenarioContext {

    private static final int MAX_STEPS = 600;
    private static final long MAX_RUN_MS = 10 * 60 * 1000L;

    public final JSONObject triggerData;
    private final Map<String, String> locals = new LinkedHashMap<>();
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final long startedAt = System.currentTimeMillis();
    private int steps;

    public ScenarioContext(JSONObject triggerData) {
        this.triggerData = triggerData == null ? new JSONObject() : triggerData;
    }

    public String get(Context c, String name) {
        if (name == null) return "";
        String local = locals.get(name);
        if (local != null) return local;
        return ScenarioVariables.get(c, name);
    }

    public void set(Context c, String name, String value, boolean global) {
        if (name == null || name.trim().isEmpty()) return;
        String key = name.trim();
        if (global) {
            ScenarioVariables.set(c, key, value);
        } else {
            locals.put(key, value == null ? "" : value);
        }
    }

    public String triggerString(String key, String fallback) {
        return triggerData.optString(key, fallback);
    }

    public boolean cancelled() {
        return cancelled.get() || Thread.currentThread().isInterrupted();
    }

    public void cancel() {
        cancelled.set(true);
    }

    public boolean timedOut() {
        return System.currentTimeMillis() - startedAt > MAX_RUN_MS;
    }

    /** true, пока лимит шагов и общий таймаут не исчерпаны. */
    public boolean nextStep() {
        return !timedOut() && ++steps <= MAX_STEPS;
    }

    public long elapsedMs() {
        return System.currentTimeMillis() - startedAt;
    }
}
