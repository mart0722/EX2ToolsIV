package com.ex2tools.iv.scenarios;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.telephony.TelephonyManager;

import com.ex2tools.iv.LogStore;
import com.ex2tools.iv.NotificationHelper;
import com.ex2tools.iv.Prefs;
import com.ex2tools.iv.body.BodyController;
import com.ex2tools.iv.car.CarProps;
import com.ex2tools.iv.car.RvcBlackBackground;
import com.ex2tools.iv.car.Telemetry;
import com.ex2tools.iv.car.Ttl65;
import com.ex2tools.iv.screenshot.ScreenshotTaker;
import com.ex2tools.iv.service.NavFixService;
import com.ex2tools.iv.servicemode.ServiceModeManager;
import com.ex2tools.iv.state.VehicleState;
import com.ex2tools.iv.status.StatusIconService;
import com.ex2tools.iv.tasks.TaskEntry;
import com.ex2tools.iv.tasks.TaskPanel;
import com.ex2tools.iv.tasks.Tasks;
import com.ex2tools.iv.vehicle.VhalGateway;
import com.ex2tools.iv.widgets.OverlayWidgetService;
import com.ex2tools.iv.widgets.WidgetsCommon;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Проверка условий и выполнение действий сценария. */
public final class ScenarioEngine {

    private static final int MAX_DEPTH = 8;
    private static final int MAX_REPEAT = 100;
    private static TaskPanel taskPanel;

    private ScenarioEngine() {
    }

    private static final class RunState {
        boolean stopped;
        boolean limit;
        boolean cancelled;
        boolean error;
        boolean conditionStop;
    }

    public static boolean matchesTrigger(Context c, ScenarioRule trigger,
                                         String type, JSONObject event) {
        if (trigger == null || !trigger.type.equals(type)) return false;
        switch (type) {
            case ScenarioTypes.T_GEAR:
                return trigger.string("gear", "P").equals(event.optString("gear", ""));
            case ScenarioTypes.T_TIME:
                return timeBetween(c, trigger);
            case ScenarioTypes.T_APP_OPEN:
                return trigger.string("package", "").equals(event.optString("package", ""));
            case ScenarioTypes.T_APP_CLOSE:
                return trigger.string("package", "").equals(event.optString("package", ""));
            case ScenarioTypes.T_WIFI_SSID:
                return trigger.string("ssid", "").trim()
                        .equalsIgnoreCase(event.optString("ssid", "").trim());
            case ScenarioTypes.T_VOICE:
                String phrase = trigger.string("phrase", "").trim().toLowerCase(Locale.ROOT);
                String spoken = event.optString("text", "").trim().toLowerCase(Locale.ROOT);
                return !phrase.isEmpty() && spoken.contains(phrase);
            case ScenarioTypes.T_STEERING:
                return trigger.string("code", "").equals(event.optString("code", ""));
            case ScenarioTypes.T_WEEKDAY:
                return dayInList(trigger.string("days", ""), event.optString("day", ""));
            default:
                return true;
        }
    }

    public static boolean conditionsMet(Context c, Scenario scenario) {
        return conditionsMet(c, scenario, new ScenarioContext(null));
    }

    public static boolean conditionsMet(Context c, Scenario scenario, ScenarioContext ctx) {
        return conditionsMet(c, scenario, ctx, true);
    }

    private static boolean conditionsMet(Context c, Scenario scenario, ScenarioContext ctx,
                                         boolean log) {
        if (scenario.conditions.isEmpty()) return true;
        boolean or = "OR".equalsIgnoreCase(scenario.conditionMode);
        boolean anyMet = false;
        for (ScenarioRule condition : scenario.conditions) {
            boolean met = conditionMet(c, condition, ctx);
            if (condition.bool("negate", false)) met = !met;
            if (or) {
                if (met) return true;
            } else if (!met) {
                if (log) {
                    LogStore.add(c, "scenario " + scenario.name + ": condition failed "
                            + condition.type);
                }
                return false;
            }
            anyMet = true;
        }
        return or ? false : anyMet;
    }

    /** Проверка окружения перед действиями; переменные сценария не учитываются. */
    private static boolean environmentalConditionsMet(Context c, Scenario scenario,
                                                      ScenarioContext ctx) {
        java.util.List<ScenarioRule> conditions = new java.util.ArrayList<>();
        for (ScenarioRule condition : scenario.conditions) {
            if (condition != null && !ScenarioTypes.C_VARIABLE.equals(condition.type)) {
                conditions.add(condition);
            }
        }
        if (conditions.isEmpty()) return true;
        boolean or = "OR".equalsIgnoreCase(scenario.conditionMode);
        boolean anyMet = false;
        for (ScenarioRule condition : conditions) {
            boolean met = conditionMet(c, condition, ctx);
            if (condition.bool("negate", false)) met = !met;
            if (or) {
                if (met) return true;
            } else if (!met) {
                return false;
            }
            anyMet = true;
        }
        return or ? false : anyMet;
    }

    private static boolean conditionMet(Context c, ScenarioRule rule, ScenarioContext ctx) {
        if (rule == null) return true;
        switch (rule.type) {
            case ScenarioTypes.C_GEAR:
                return gearMatches(c, rule.string("gear", "P"));
            case ScenarioTypes.C_IGNITION:
                Boolean ignition = Telemetry.ignitionOn();
                return ignition != null && ignition == rule.bool("on", true);
            case ScenarioTypes.C_SCREEN:
                PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
                boolean on = pm != null && pm.isInteractive();
                return on == rule.bool("on", true);
            case ScenarioTypes.C_TIME:
                return timeBetween(c, rule);
            case ScenarioTypes.C_APP_OPEN:
                return rule.string("package", "").equals(
                        ScenarioForeground.foregroundPackage(c));
            case ScenarioTypes.C_WIFI:
                return Telemetry.wifiEnabled(c) == rule.bool("on", true);
            case ScenarioTypes.C_CALL:
                return rule.string("state", "idle").equals(callState(c));
            case ScenarioTypes.C_VARIABLE:
                String expected = ScenarioValue.resolve(c, ctx, rule.string("value", ""));
                return ScenarioValue.compare(ctx.get(c, rule.string("name", "")),
                        rule.string("op", "="), expected);
            case ScenarioTypes.C_SPEED:
                return ScenarioValue.compare(String.valueOf(Math.round(WidgetsCommon.readSpeed(c))),
                        rule.string("op", ">"), rule.string("value", "0"));
            case ScenarioTypes.C_SOC:
                Integer soc = WidgetsCommon.readSoc();
                return ScenarioValue.compare(String.valueOf(soc == null ? -1 : soc),
                        rule.string("op", ">"), rule.string("value", "0"));
            case ScenarioTypes.C_RANGE:
                float range = WidgetsCommon.readRangeKm();
                return ScenarioValue.compare(formatNumber(range),
                        rule.string("op", ">"), rule.string("value", "0"));
            case ScenarioTypes.C_DOOR:
                return doorOpen(c, rule.string("door", "driver")) == rule.bool("open", true);
            case ScenarioTypes.C_WIFI_SSID:
                return currentSsid(c).equalsIgnoreCase(rule.string("ssid", "").trim());
            case ScenarioTypes.C_SCENARIO_RUNNING:
                return ScenarioService.isRunning(rule.string("id", ""));
            case ScenarioTypes.C_WEEKDAY:
                return dayInList(rule.string("days", ""), String.valueOf(todayCode()));
            default:
                return true;
        }
    }

    public static void run(Context c, Scenario scenario, String triggerType) {
        run(c, scenario, triggerType, new JSONObject(), false);
    }

    public static void run(Context c, Scenario scenario, String triggerType, JSONObject triggerData) {
        run(c, scenario, triggerType, triggerData, false);
    }

    public static void run(Context c, Scenario scenario, String triggerType, JSONObject triggerData,
                           boolean force) {
        if (scenario == null) return;
        if (!force && !scenario.enabled) return;
        if (ScenarioService.isCancelled(scenario.id)) {
            ScenarioJournal.add(c, scenario.name, triggerType, "STOP", "отменён до запуска");
            return;
        }
        ScenarioContext ctx = new ScenarioContext(triggerData);
        if (!conditionsMet(c, scenario, ctx)) return;
        LogStore.add(c, "scenario " + scenario.name + ": run " + triggerType);
        ScenarioJournal.add(c, scenario.name, triggerType, "RUN", "");
        RunState state = new RunState();
        String result = "OK";
        String message = "";
        ScenarioService.registerActive(scenario.id, ctx);
        try {
            executeRules(c, scenario, scenario.actions, ctx, state, 0);
            if (state.cancelled) {
                result = "STOP";
                message = "отменён вручную";
            } else if (state.conditionStop) {
                result = "STOP";
                message = "условия перестали выполняться";
            } else if (state.stopped) {
                result = "STOP";
                message = "остановлен действием";
            } else if (ctx.timedOut()) {
                result = "FAIL";
                message = "таймаут";
            } else if (state.limit) {
                result = "FAIL";
                message = "лимит действий";
            } else if (state.error) {
                result = "FAIL";
                message = "ошибка действия";
            }
        } catch (Throwable t) {
            result = "FAIL";
            message = String.valueOf(t);
            LogStore.add(c, "scenario " + scenario.name + " failed: " + t);
        } finally {
            ScenarioService.unregisterActive(scenario.id);
        }
        long elapsed = ctx.elapsedMs();
        ScenarioJournal.add(c, scenario.name, triggerType, result,
                (message.isEmpty() ? "" : message + ", ") + elapsed + " мс");
        if (state.stopped) {
            LogStore.add(c, "scenario " + scenario.name + ": stopped by action");
        }
    }

    private static void executeRules(Context c, Scenario scenario, java.util.List<ScenarioRule> rules,
                                     ScenarioContext ctx, RunState state, int depth) {
        if (rules == null || depth > MAX_DEPTH) return;
        for (ScenarioRule action : rules) {
            if (ctx.cancelled()) {
                state.cancelled = true;
                return;
            }
            if (state.stopped) return;
            if (depth == 0 && !environmentalConditionsMet(c, scenario, ctx)) {
                state.conditionStop = true;
                return;
            }
            if (!ctx.nextStep()) {
                state.limit = true;
                LogStore.add(c, "scenario " + scenario.name + ": step/time limit reached");
                return;
            }
            try {
                executeAction(c, scenario, action, ctx, state, depth);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable t) {
                state.error = true;
                ScenarioJournal.add(c, scenario.name, action.type, "ERROR", String.valueOf(t));
                LogStore.add(c, "scenario " + scenario.name + ": action " + action.type
                        + " failed: " + t);
            }
        }
    }

    private static void executeAction(Context c, Scenario scenario, ScenarioRule action,
                                      ScenarioContext ctx, RunState state, int depth)
            throws InterruptedException {
        if (action == null) return;
        switch (action.type) {
            case ScenarioTypes.A_OPEN_APP:
                openApp(c, scenario, ScenarioValue.resolve(c, ctx, action.string("package", "")));
                break;
            case ScenarioTypes.A_WAIT:
                sleep(c, ctx, Math.max(0L, Math.min(60_000L, action.integer("ms", 1000))));
                break;
            case ScenarioTypes.A_WAIT_UNTIL:
                waitUntil(c, scenario, action, ctx, state, depth);
                break;
            case ScenarioTypes.A_HIDE_OVERLAYS:
                Prefs.setOverlayPinnedHidden(c, action.bool("hidden", true));
                OverlayWidgetService.requestUpdate(c);
                break;
            case ScenarioTypes.A_SET_TEMP:
                float value = ScenarioValue.floatValue(
                        ScenarioValue.resolve(c, ctx, action.string("value", "22")), 22f);
                WidgetsCommon.setTemp(c, Math.max(17f, Math.min(32f, value)));
                break;
            case ScenarioTypes.A_SET_FAN:
                WidgetsCommon.setFan(Math.max(0, Math.min(7,
                        ScenarioValue.intValue(ScenarioValue.resolve(c, ctx,
                                action.string("level", "1")), 1))));
                break;
            case ScenarioTypes.A_WHEEL_HEAT:
                WidgetsCommon.setWheelHeatLevel(c, Math.max(0, Math.min(3,
                        ScenarioValue.intValue(ScenarioValue.resolve(c, ctx,
                                action.string("level", "1")), 1))));
                break;
            case ScenarioTypes.A_SEAT_HEAT:
                int area = action.integer("area", 1) == 4 ? 4 : 1;
                WidgetsCommon.setSeatHeat(c, area, Math.max(0, Math.min(3,
                        ScenarioValue.intValue(ScenarioValue.resolve(c, ctx,
                                action.string("level", "1")), 1))));
                break;
            case ScenarioTypes.A_NOTIFY:
                String text = ScenarioValue.resolve(c, ctx, action.string("text", ""));
                NotificationHelper.scenarioNotice(c, text.isEmpty()
                        ? scenario.name : scenario.name + ": " + text);
                break;
            case ScenarioTypes.A_SET_VAR:
                ctx.set(c, action.string("name", ""),
                        ScenarioValue.resolve(c, ctx, action.string("value", "")),
                        action.bool("global", false));
                break;
            case ScenarioTypes.A_CHANGE_VAR:
                String name = action.string("name", "");
                int delta = ScenarioValue.intValue(ScenarioValue.resolve(c, ctx,
                        action.string("delta", "1")), 1);
                int current = ScenarioValue.intValue(ctx.get(c, name), 0);
                ctx.set(c, name, String.valueOf(current + delta), action.bool("global", false));
                break;
            case ScenarioTypes.A_COPY_VAR:
                String from = action.string("from", "");
                String to = action.string("to", "");
                ctx.set(c, to, ctx.get(c, from), action.bool("global", false));
                break;
            case ScenarioTypes.A_IF:
                if (paramsConditionsMet(c, action, ctx, "conditions")) {
                    executeRules(c, scenario, rulesFrom(action.params.optJSONArray("actions")),
                            ctx, state, depth + 1);
                } else {
                    executeRules(c, scenario, rulesFrom(action.params.optJSONArray("else")),
                            ctx, state, depth + 1);
                }
                break;
            case ScenarioTypes.A_REPEAT:
                int count = Math.max(1, Math.min(MAX_REPEAT,
                        ScenarioValue.intValue(ScenarioValue.resolve(c, ctx,
                                action.string("count", "2")), 2)));
                java.util.List<ScenarioRule> body =
                        rulesFrom(action.params.optJSONArray("actions"));
                for (int i = 0; i < count; i++) {
                    if (ctx.cancelled() || state.stopped) return;
                    executeRules(c, scenario, body, ctx, state, depth + 1);
                }
                break;
            case ScenarioTypes.A_RUN_SCENARIO:
                ScenarioService.runManual(c, action.string("id", ""));
                break;
            case ScenarioTypes.A_STOP:
                state.stopped = true;
                break;
            case ScenarioTypes.A_SET_AC:
                WidgetsCommon.setAc(c, action.bool("on", true));
                break;
            case ScenarioTypes.A_SET_RECIRC:
                WidgetsCommon.setRecirc(c, action.bool("on", true));
                break;
            case ScenarioTypes.A_CLIMATE:
                boolean wantOn = action.bool("on", true);
                if (Boolean.TRUE.equals(WidgetsCommon.readAc()) != wantOn) {
                    WidgetsCommon.toggleClimate(c);
                }
                break;
            case ScenarioTypes.A_SET_VENT:
                WidgetsCommon.setVent(ScenarioValue.intValue(
                        ScenarioValue.resolve(c, ctx, action.string("value", "1")), 1));
                break;
            case ScenarioTypes.A_SET_DRIVE:
                WidgetsCommon.applyDrive(c, ScenarioValue.intValue(
                        ScenarioValue.resolve(c, ctx, action.string("value", "0")), 0));
                break;
            case ScenarioTypes.A_SET_REGEN:
                WidgetsCommon.applyRegen(c, ScenarioValue.intValue(
                        ScenarioValue.resolve(c, ctx, action.string("value", "0")), 0));
                break;
            case ScenarioTypes.A_SET_REAR_DEFROST:
                WidgetsCommon.setRearDefrost(c, action.bool("on", true));
                break;
            case ScenarioTypes.A_SET_WINDSHIELD_HEAT:
                WidgetsCommon.setWindshieldHeat(c, action.bool("on", true));
                break;
            case ScenarioTypes.A_SET_WINDOW:
                WidgetsCommon.setWindow(c,
                        Math.max(0, Math.min(88, ScenarioValue.intValue(
                                ScenarioValue.resolve(c, ctx,
                                        action.string("position", "0")), 0))),
                        windowAreas(action.string("window", "all")));
                break;
            case ScenarioTypes.A_NAVFIX:
                if (action.bool("on", true)) NavFixService.start(c);
                else NavFixService.stop(c);
                break;
            case ScenarioTypes.A_TTL65: {
                // Keep the Settings switch and the boot reapply in step with the scenario.
                boolean on = action.bool("on", true);
                if (Ttl65.apply(c, on)) Prefs.setTtl65(c, on);
                break;
            }
            case ScenarioTypes.A_OPEN_COMPONENT:
                openComponent(c, ScenarioValue.resolve(c, ctx, action.string("package", "")),
                        ScenarioValue.resolve(c, ctx, action.string("component", "")));
                break;
            case ScenarioTypes.A_CLOSE_APP:
                closeApp(c, ScenarioValue.resolve(c, ctx, action.string("package", "")));
                break;
            case ScenarioTypes.A_SPEAK:
                ScenarioSpeech.speak(c, ScenarioValue.resolve(c, ctx, action.string("text", "")));
                break;
            case ScenarioTypes.A_OPEN_SETTINGS:
                openSettings(c, action.string("screen", "wifi"));
                break;
            case ScenarioTypes.A_STATUS_ICON:
                setStatusIcon(c, action.string("icon", ""), action.bool("on", true));
                break;
            case ScenarioTypes.A_SCREENSHOT:
                ScreenshotTaker.take(c, (ok, result) -> LogStore.add(c,
                        "scenario screenshot: " + (ok ? result : "failed " + result)));
                break;
            case ScenarioTypes.A_LOCK_DOORS:
                BodyController.get().setDoorsLock(action.bool("on", true));
                break;
            case ScenarioTypes.A_RVC:
                if (action.bool("on", true)) RvcBlackBackground.apply(c);
                else RvcBlackBackground.remove(c);
                break;
            case ScenarioTypes.A_SERVICE_MODE:
                if (action.bool("on", true)) ServiceModeManager.hideAll(c);
                else ServiceModeManager.restoreAll(c);
                break;
            case ScenarioTypes.A_ENABLE_SCENARIO:
                setScenarioEnabled(c, action.string("id", ""), action.bool("on", true));
                break;
            case ScenarioTypes.A_OVERLAY:
                Prefs.setOverlayEnabled(c, action.string("key", ""), action.bool("on", true));
                OverlayWidgetService.sync(c);
                break;
            case ScenarioTypes.A_CALL_STATUS_ICONS:
                Prefs.setHideStatusIconsDuringCall(c, action.bool("on", true));
                StatusIconService.sync(c);
                break;
            case ScenarioTypes.A_TASK_MANAGER:
                showTaskPanel(c);
                break;
            default:
                break;
        }
    }

    private static void waitUntil(Context c, Scenario scenario, ScenarioRule action,
                                  ScenarioContext ctx, RunState state, int depth)
            throws InterruptedException {
        long timeout = Math.max(0L, Math.min(300_000L, action.integer("timeoutMs", 10_000)));
        long deadline = System.currentTimeMillis() + timeout;
        while (!ctx.cancelled() && !state.stopped) {
            if (paramsConditionsMet(c, action, ctx, "conditions")) return;
            if (System.currentTimeMillis() >= deadline) {
                LogStore.add(c, "scenario " + scenario.name + ": wait-until timeout");
                break;
            }
            Thread.sleep(250L);
        }
        if (!ctx.cancelled() && !state.stopped) {
            executeRules(c, scenario, rulesFrom(action.params.optJSONArray("timeoutActions")),
                    ctx, state, depth + 1);
        }
    }

    private static void sleep(Context c, ScenarioContext ctx, long ms) throws InterruptedException {
        long end = System.currentTimeMillis() + ms;
        while (ms > 0) {
            if (ctx.cancelled()) throw new InterruptedException();
            long slice = Math.min(200L, end - System.currentTimeMillis());
            if (slice <= 0) break;
            Thread.sleep(slice);
            ms = end - System.currentTimeMillis();
        }
    }

    private static boolean paramsConditionsMet(Context c, ScenarioRule action,
                                               ScenarioContext ctx, String key) {
        JSONArray array = action.params.optJSONArray(key);
        if (array == null || array.length() == 0) return true;
        for (int i = 0; i < array.length(); i++) {
            ScenarioRule condition = ScenarioRule.fromJson(array.optJSONObject(i));
            if (condition == null) continue;
            boolean met = conditionMet(c, condition, ctx);
            if (condition.bool("negate", false)) met = !met;
            if (!met) return false;
        }
        return true;
    }

    private static java.util.List<ScenarioRule> rulesFrom(JSONArray array) {
        java.util.List<ScenarioRule> out = new java.util.ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            ScenarioRule rule = ScenarioRule.fromJson(array.optJSONObject(i));
            if (rule != null) out.add(rule);
        }
        return out;
    }

    private static int[] windowAreas(String window) {
        switch (window == null ? "all" : window) {
            case "fl":
                return new int[]{16};
            case "fr":
                return new int[]{64};
            case "rl":
                return new int[]{256};
            case "rr":
                return new int[]{1024};
            case "front":
                return new int[]{16, 64};
            case "rear":
                return new int[]{256, 1024};
            case "all":
            default:
                return new int[]{16, 64, 256, 1024};
        }
    }

    private static void openApp(Context c, Scenario scenario, String pkg) {
        if (pkg == null || pkg.isEmpty()) {
            ScenarioJournal.add(c, scenario.name, "OPEN_APP", "FAIL", "пустой пакет");
            LogStore.add(c, "scenario: open app with empty package");
            return;
        }
        PackageManager pm = c.getPackageManager();
        Intent launch = pm.getLaunchIntentForPackage(pkg);
        if (launch == null) launch = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (launch == null) {
            ScenarioJournal.add(c, scenario.name, "OPEN_APP", "FAIL",
                    "нет launch intent: " + pkg);
            LogStore.add(c, "scenario: no launch intent for " + pkg);
            return;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            c.startActivity(launch);
            ScenarioJournal.add(c, scenario.name, "OPEN_APP", "OK", pkg);
            LogStore.add(c, "scenario: launched " + pkg);
        } catch (Throwable t) {
            ScenarioJournal.add(c, scenario.name, "OPEN_APP", "FAIL", String.valueOf(t));
            LogStore.add(c, "scenario: launch " + pkg + " failed: " + t);
        }
    }

    private static void openComponent(Context c, String pkg, String className) {
        if (pkg == null || pkg.isEmpty()) return;
        try {
            Intent intent;
            if (className != null && !className.trim().isEmpty()) {
                intent = new Intent().setClassName(pkg, className.trim());
            } else {
                intent = c.getPackageManager().getLaunchIntentForPackage(pkg);
            }
            if (intent == null) {
                LogStore.add(c, "scenario: no component " + pkg + "/" + className);
                return;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
        } catch (Throwable t) {
            LogStore.add(c, "scenario: open component failed: " + t);
        }
    }

    private static void closeApp(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        boolean closed = false;
        try {
            for (TaskEntry entry : Tasks.load(c)) {
                if (pkg.equals(entry.packageName) && Tasks.close(c, entry)) closed = true;
            }
            if (!closed) {
                ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) {
                    am.killBackgroundProcesses(pkg);
                    closed = true;
                }
            }
        } catch (Throwable t) {
            LogStore.add(c, "scenario: close app " + pkg + " failed: " + t);
        }
        if (!closed) LogStore.add(c, "scenario: close app " + pkg + " not found");
    }

    private static void openSettings(Context c, String screen) {
        Intent intent;
        switch (screen == null ? "" : screen) {
            case "bluetooth":
                intent = new Intent(Settings.ACTION_BLUETOOTH_SETTINGS);
                break;
            case "display":
                intent = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
                break;
            case "sound":
                intent = new Intent(Settings.ACTION_SOUND_SETTINGS);
                break;
            case "apps":
                intent = new Intent(Settings.ACTION_APPLICATION_SETTINGS);
                break;
            case "overlay":
                intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + c.getPackageName()));
                break;
            case "battery":
                intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                break;
            case "location":
                intent = new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS);
                break;
            case "wifi":
            default:
                intent = new Intent(Settings.ACTION_WIFI_SETTINGS);
                break;
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            c.startActivity(intent);
        } catch (Throwable t) {
            try {
                c.startActivity(new Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Throwable ignored) {
            }
            LogStore.add(c, "scenario: open settings failed: " + t);
        }
    }

    private static void setStatusIcon(Context c, String icon, boolean on) {
        switch (icon == null ? "" : icon) {
            case "overlay":
                Prefs.setStatusOverlayToggle(c, on);
                break;
            case "wifi":
                Prefs.setStatus(c, "status_wifi_enabled", on);
                break;
            case "battery":
                Prefs.setStatus(c, "status_battery_enabled", on);
                break;
            case "temp":
                Prefs.setStatus(c, "status_temp_ext_enabled", on);
                break;
            case "total":
                Prefs.setStatus(c, "status_total_km_enabled", on);
                break;
            case "trip":
                Prefs.setStatus(c, "status_trip_km_enabled", on);
                break;
            case "brightness":
                Prefs.setStatus(c, "status_brightness_enabled", on);
                break;
            default:
                return;
        }
        StatusIconService.sync(c);
    }

    private static void showTaskPanel(Context c) {
        final Context app = c.getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                if (taskPanel != null) taskPanel.dismiss();
                taskPanel = new TaskPanel(app);
                taskPanel.show();
            } catch (Throwable t) {
                LogStore.add(app, "scenario task panel failed: " + t);
            }
        });
    }

    private static void setScenarioEnabled(Context c, String id, boolean on) {        if (id == null || id.isEmpty()) return;
        java.util.List<Scenario> list = ScenarioStore.load(c);
        boolean found = false;
        for (Scenario scenario : list) {
            if (id.equals(scenario.id)) {
                scenario.enabled = on;
                found = true;
                break;
            }
        }
        if (found) ScenarioStore.save(c, list);
    }

    public static boolean doorOpen(Context c, String door) {
        String key = door == null ? "driver" : door;
        if ("any".equals(key)) {
            for (int area : new int[]{1, 4, 16, 64}) {
                if (readDoor(c, area)) return true;
            }
            return false;
        }
        int area = switch (key) {
            case "passenger" -> 4;
            case "rearLeft" -> 16;
            case "rearRight" -> 64;
            default -> 1;
        };
        return readDoor(c, area);
    }

    private static boolean readDoor(Context c, int area) {
        try {
            Integer value = VehicleState.get().intValue(CarProps.DOOR_POS, area);
            if (value != null) return value > 0;
        } catch (Throwable ignored) {
        }
        try {
            return VhalGateway.get().readInt(CarProps.DOOR_MOVE, area) > 0;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static String currentSsid(Context c) {
        try {
            WifiManager manager = (WifiManager) c.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (manager == null) return "";
            WifiInfo info = manager.getConnectionInfo();
            if (info == null) return "";
            String ssid = info.getSSID();
            if (ssid == null) return "";
            if (ssid.length() > 1 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
                ssid = ssid.substring(1, ssid.length() - 1);
            }
            return "<unknown ssid>".equalsIgnoreCase(ssid) ? "" : ssid;
        } catch (Throwable t) {
            return "";
        }
    }

    /** Понедельник = 1 … воскресенье = 7. */
    public static int todayCode() {
        int day = Calendar.getInstance().get(Calendar.DAY_OF_WEEK);
        return day == Calendar.SUNDAY ? 7 : day - 1;
    }

    private static boolean dayInList(String days, String day) {
        if (days == null || days.isEmpty() || day == null || day.isEmpty()) return false;
        for (String part : days.split(",")) {
            if (part.trim().equals(day)) return true;
        }
        return false;
    }

    private static boolean gearMatches(Context c, String gear) {
        int value = Telemetry.gear(c);
        if ("P".equals(gear)) return value == CarProps.GEAR_PARK;
        if ("D".equals(gear)) return value == CarProps.GEAR_DRIVE;
        return false;
    }

    private static boolean timeBetween(Context c, ScenarioRule rule) {
        int now = nowMinutes();
        int from = parseMinutes(rule.string("from", "00:00"), 0);
        int to = parseMinutes(rule.string("to", "23:59"), 23 * 60 + 59);
        if (from <= to) return now >= from && now <= to;
        return now >= from || now <= to;
    }

    private static int nowMinutes() {
        Calendar calendar = Calendar.getInstance();
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
    }

    private static int parseMinutes(String raw, int fallback) {
        try {
            Date date = new SimpleDateFormat("HH:mm", Locale.US).parse(raw);
            if (date == null) return fallback;
            Calendar calendar = Calendar.getInstance();
            calendar.setTime(date);
            return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String callState(Context c) {
        try {
            TelephonyManager tm = (TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return "idle";
            return switch (tm.getCallState()) {
                case TelephonyManager.CALL_STATE_RINGING -> "ringing";
                case TelephonyManager.CALL_STATE_OFFHOOK -> "offhook";
                default -> "idle";
            };
        } catch (Throwable t) {
            return "idle";
        }
    }

    private static String formatNumber(float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) return "-1";
        if (Math.abs(value - Math.rint(value)) < 0.05f) {
            return String.valueOf(Math.round(value));
        }
        return String.format(Locale.US, "%.1f", value);
    }
}
