package com.ex2tools.iv.scenarios;

import android.content.Context;
import android.content.pm.PackageManager;

import com.ex2tools.iv.R;

/** Словарь типов и человекочитаемые подписи для сценариев. */
public final class ScenarioTypes {

    public static final String T_BOOT = "BOOT";
    public static final String T_SCREEN_ON = "SCREEN_ON";
    public static final String T_SCREEN_OFF = "SCREEN_OFF";
    public static final String T_UNLOCK = "USER_PRESENT";
    public static final String T_IGNITION_ON = "IGNITION_ON";
    public static final String T_IGNITION_OFF = "IGNITION_OFF";
    public static final String T_GEAR = "GEAR";
    public static final String T_TIME = "TIME";
    public static final String T_APP_OPEN = "APP_OPEN";
    public static final String T_MANUAL = "MANUAL";
    public static final String T_WIFI_ON = "WIFI_ON";
    public static final String T_WIFI_OFF = "WIFI_OFF";
    public static final String T_USB_ON = "USB_ON";
    public static final String T_USB_OFF = "USB_OFF";
    public static final String T_CALL_RINGING = "CALL_RINGING";
    public static final String T_CALL_OFFHOOK = "CALL_OFFHOOK";
    public static final String T_CALL_IDLE = "CALL_IDLE";
    public static final String T_CHARGING_ON = "CHARGING_ON";
    public static final String T_CHARGING_OFF = "CHARGING_OFF";
    public static final String T_SPEED = "SPEED";
    public static final String T_SOC = "SOC";
    public static final String T_RANGE = "RANGE";
    public static final String T_VOICE = "VOICE";
    public static final String T_DOOR = "DOOR";
    public static final String T_APP_CLOSE = "APP_CLOSE";
    public static final String T_WIFI_SSID = "WIFI_SSID";
    public static final String T_STEERING = "STEERING";
    public static final String T_WEEKDAY = "WEEKDAY";
    public static final String T_APP_RUN = "APP_RUN";
    public static final String T_WAKE = "WAKE";

    public static final String C_GEAR = "COND_GEAR";
    public static final String C_IGNITION = "COND_IGNITION";
    public static final String C_SCREEN = "COND_SCREEN";
    public static final String C_TIME = "COND_TIME";
    public static final String C_APP_OPEN = "COND_APP";
    public static final String C_WIFI = "COND_WIFI";
    public static final String C_CALL = "COND_CALL";
    public static final String C_VARIABLE = "COND_VARIABLE";
    public static final String C_SPEED = "COND_SPEED";
    public static final String C_SOC = "COND_SOC";
    public static final String C_RANGE = "COND_RANGE";
    public static final String C_DOOR = "COND_DOOR";
    public static final String C_WIFI_SSID = "COND_WIFI_SSID";
    public static final String C_SCENARIO_RUNNING = "COND_SCENARIO_RUNNING";
    public static final String C_WEEKDAY = "COND_WEEKDAY";

    public static final String A_OPEN_APP = "OPEN_APP";
    public static final String A_WAIT = "WAIT";
    public static final String A_HIDE_OVERLAYS = "HIDE_OVERLAYS";
    public static final String A_SET_TEMP = "SET_TEMP";
    public static final String A_SET_FAN = "SET_FAN";
    public static final String A_WHEEL_HEAT = "WHEEL_HEAT";
    public static final String A_SEAT_HEAT = "SEAT_HEAT";
    public static final String A_NOTIFY = "NOTIFY";
    public static final String A_SET_VAR = "SET_VAR";
    public static final String A_CHANGE_VAR = "CHANGE_VAR";
    public static final String A_COPY_VAR = "COPY_VAR";
    public static final String A_IF = "IF";
    public static final String A_REPEAT = "REPEAT";
    public static final String A_WAIT_UNTIL = "WAIT_UNTIL";
    public static final String A_RUN_SCENARIO = "RUN_SCENARIO";
    public static final String A_STOP = "STOP";
    public static final String A_SET_AC = "SET_AC";
    public static final String A_SET_RECIRC = "SET_RECIRC";
    public static final String A_SET_VENT = "SET_VENT";
    public static final String A_SET_DRIVE = "SET_DRIVE";
    public static final String A_SET_REGEN = "SET_REGEN";
    public static final String A_SET_REAR_DEFROST = "SET_REAR_DEFROST";
    public static final String A_SET_WINDSHIELD_HEAT = "SET_WINDSHIELD_HEAT";
    public static final String A_SET_WINDOW = "SET_WINDOW";
    public static final String A_CLIMATE = "CLIMATE";
    public static final String A_NAVFIX = "NAVFIX";
    public static final String A_TTL65 = "TTL65";
    public static final String A_OPEN_COMPONENT = "OPEN_COMPONENT";
    public static final String A_CLOSE_APP = "CLOSE_APP";
    public static final String A_SPEAK = "SPEAK";
    public static final String A_OPEN_SETTINGS = "OPEN_SETTINGS";
    public static final String A_STATUS_ICON = "STATUS_ICON";
    public static final String A_SCREENSHOT = "SCREENSHOT";
    public static final String A_LOCK_DOORS = "LOCK_DOORS";
    public static final String A_RVC = "RVC";
    public static final String A_SERVICE_MODE = "SERVICE_MODE";
    public static final String A_ENABLE_SCENARIO = "ENABLE_SCENARIO";
    public static final String A_OVERLAY = "OVERLAY";
    public static final String A_CALL_STATUS_ICONS = "CALL_STATUS_ICONS";
    public static final String A_TASK_MANAGER = "TASK_MANAGER";

    private ScenarioTypes() {
    }

    public static String triggerLabel(Context c, String type) {
        int res = switch (type == null ? "" : type) {
            case T_BOOT -> R.string.scenarios_trigger_boot;
            case T_SCREEN_ON -> R.string.scenarios_trigger_screen_on;
            case T_SCREEN_OFF -> R.string.scenarios_trigger_screen_off;
            case T_UNLOCK -> R.string.scenarios_trigger_unlock;
            case T_IGNITION_ON -> R.string.scenarios_trigger_ignition_on;
            case T_IGNITION_OFF -> R.string.scenarios_trigger_ignition_off;
            case T_GEAR -> R.string.scenarios_trigger_gear;
            case T_TIME -> R.string.scenarios_trigger_time;
            case T_APP_OPEN -> R.string.scenarios_trigger_app_open;
            case T_MANUAL -> R.string.scenarios_trigger_manual;
            case T_WIFI_ON -> R.string.scenarios_trigger_wifi_on;
            case T_WIFI_OFF -> R.string.scenarios_trigger_wifi_off;
            case T_USB_ON -> R.string.scenarios_trigger_usb_on;
            case T_USB_OFF -> R.string.scenarios_trigger_usb_off;
            case T_CALL_RINGING -> R.string.scenarios_trigger_call_ringing;
            case T_CALL_OFFHOOK -> R.string.scenarios_trigger_call_offhook;
            case T_CALL_IDLE -> R.string.scenarios_trigger_call_idle;
            case T_CHARGING_ON -> R.string.scenarios_trigger_charging_on;
            case T_CHARGING_OFF -> R.string.scenarios_trigger_charging_off;
            case T_SPEED -> R.string.scenarios_trigger_speed;
            case T_SOC -> R.string.scenarios_trigger_soc;
            case T_RANGE -> R.string.scenarios_trigger_range;
            case T_VOICE -> R.string.scenarios_trigger_voice;
            case T_DOOR -> R.string.scenarios_trigger_door;
            case T_APP_CLOSE -> R.string.scenarios_trigger_app_close;
            case T_WIFI_SSID -> R.string.scenarios_trigger_wifi_ssid;
            case T_STEERING -> R.string.scenarios_trigger_steering;
            case T_WEEKDAY -> R.string.scenarios_trigger_weekday;
            case T_APP_RUN -> R.string.scenarios_trigger_app_run;
            case T_WAKE -> R.string.scenarios_trigger_wake;
            default -> 0;
        };
        return res == 0 ? type : c.getString(res);
    }

    public static String conditionLabel(Context c, String type) {
        int res = switch (type == null ? "" : type) {
            case C_GEAR -> R.string.scenarios_condition_gear;
            case C_IGNITION -> R.string.scenarios_condition_ignition;
            case C_SCREEN -> R.string.scenarios_condition_screen;
            case C_TIME -> R.string.scenarios_condition_time;
            case C_APP_OPEN -> R.string.scenarios_condition_app;
            case C_WIFI -> R.string.scenarios_condition_wifi;
            case C_CALL -> R.string.scenarios_condition_call;
            case C_VARIABLE -> R.string.scenarios_condition_variable;
            case C_SPEED -> R.string.scenarios_condition_speed;
            case C_SOC -> R.string.scenarios_condition_soc;
            case C_RANGE -> R.string.scenarios_condition_range;
            case C_DOOR -> R.string.scenarios_condition_door;
            case C_WIFI_SSID -> R.string.scenarios_condition_wifi_ssid;
            case C_SCENARIO_RUNNING -> R.string.scenarios_condition_scenario_running;
            case C_WEEKDAY -> R.string.scenarios_condition_weekday;
            default -> 0;
        };
        return res == 0 ? type : c.getString(res);
    }

    public static String actionLabel(Context c, String type) {
        int res = switch (type == null ? "" : type) {
            case A_OPEN_APP -> R.string.scenarios_action_open_app;
            case A_WAIT -> R.string.scenarios_action_wait;
            case A_HIDE_OVERLAYS -> R.string.scenarios_action_hide_overlays;
            case A_SET_TEMP -> R.string.scenarios_action_set_temp;
            case A_SET_FAN -> R.string.scenarios_action_set_fan;
            case A_WHEEL_HEAT -> R.string.scenarios_action_wheel_heat;
            case A_SEAT_HEAT -> R.string.scenarios_action_seat_heat;
            case A_NOTIFY -> R.string.scenarios_action_notify;
            case A_SET_VAR -> R.string.scenarios_action_set_var;
            case A_CHANGE_VAR -> R.string.scenarios_action_change_var;
            case A_COPY_VAR -> R.string.scenarios_action_copy_var;
            case A_IF -> R.string.scenarios_action_if;
            case A_REPEAT -> R.string.scenarios_action_repeat;
            case A_WAIT_UNTIL -> R.string.scenarios_action_wait_until;
            case A_RUN_SCENARIO -> R.string.scenarios_action_run_scenario;
            case A_STOP -> R.string.scenarios_action_stop;
            case A_SET_AC -> R.string.scenarios_action_set_ac;
            case A_SET_RECIRC -> R.string.scenarios_action_set_recirc;
            case A_SET_VENT -> R.string.scenarios_action_set_vent;
            case A_SET_DRIVE -> R.string.scenarios_action_set_drive;
            case A_SET_REGEN -> R.string.scenarios_action_set_regen;
            case A_SET_REAR_DEFROST -> R.string.scenarios_action_set_rear_defrost;
            case A_SET_WINDSHIELD_HEAT -> R.string.scenarios_action_set_windshield_heat;
            case A_SET_WINDOW -> R.string.scenarios_action_set_window;
            case A_CLIMATE -> R.string.scenarios_action_climate;
            case A_NAVFIX -> R.string.scenarios_action_navfix;
            case A_TTL65 -> R.string.scenarios_action_ttl65;
            case A_OPEN_COMPONENT -> R.string.scenarios_action_open_component;
            case A_CLOSE_APP -> R.string.scenarios_action_close_app;
            case A_SPEAK -> R.string.scenarios_action_speak;
            case A_OPEN_SETTINGS -> R.string.scenarios_action_open_settings;
            case A_STATUS_ICON -> R.string.scenarios_action_status_icon;
            case A_SCREENSHOT -> R.string.scenarios_action_screenshot;
            case A_LOCK_DOORS -> R.string.scenarios_action_lock_doors;
            case A_RVC -> R.string.scenarios_action_rvc;
            case A_SERVICE_MODE -> R.string.scenarios_action_service_mode;
            case A_ENABLE_SCENARIO -> R.string.scenarios_action_enable_scenario;
            case A_OVERLAY -> R.string.scenarios_action_overlay;
            case A_CALL_STATUS_ICONS -> R.string.scenarios_action_call_icons;
            case A_TASK_MANAGER -> R.string.scenarios_action_task_manager;
            default -> 0;
        };
        return res == 0 ? type : c.getString(res);
    }

    public static String describe(Context c, ScenarioRule rule) {
        if (rule == null) return "";
        String text = describeBase(c, rule);
        return rule.bool("negate", false) ? "НЕ " + text : text;
    }

    private static String describeBase(Context c, ScenarioRule rule) {
        if (rule == null) return "";
        String label = actionLabel(c, rule.type);
        if (label.equals(rule.type)) label = triggerLabel(c, rule.type);
        if (label.equals(rule.type)) label = conditionLabel(c, rule.type);
        switch (rule.type) {
            case T_GEAR:
            case C_GEAR:
                return label + ": " + rule.string("gear", "P");
            case T_TIME:
            case C_TIME:
                return label + ": " + rule.string("from", "00:00")
                        + "–" + rule.string("to", "23:59");
            case T_APP_OPEN:
            case C_APP_OPEN:
                return label + ": " + appLabel(c, rule.string("package", ""));
            case T_SPEED:
            case C_SPEED:
                return label + ": " + rule.string("op", ">") + " "
                        + rule.string("value", "0") + " км/ч";
            case T_SOC:
            case C_SOC:
                return label + ": " + rule.string("op", ">") + " "
                        + rule.string("value", "0") + " %";
            case T_RANGE:
            case C_RANGE:
                return label + ": " + rule.string("op", ">") + " "
                        + rule.string("value", "0") + " км";
            case T_VOICE:
                return label + ": «" + rule.string("phrase", "") + "»";
            case C_VARIABLE:
                return label + ": " + rule.string("name", "var") + " "
                        + rule.string("op", "=") + " " + rule.string("value", "");
            case A_OPEN_APP:
                return label + ": " + appLabel(c, rule.string("package", ""));
            case A_WAIT:
                return label + ": " + rule.integer("ms", 1000) + " мс";
            case A_SET_TEMP:
                return label + ": " + rule.string("value", "22");
            case A_SET_FAN:
                return label + ": " + rule.integer("level", 1);
            case A_WHEEL_HEAT:
                return label + ": " + rule.integer("level", 1);
            case A_SEAT_HEAT:
                return label + ": " + (rule.integer("area", 1) == 4 ? "пассажир" : "водитель")
                        + " / " + rule.integer("level", 1);
            case A_HIDE_OVERLAYS:
                return label + ": " + (rule.bool("hidden", true) ? "скрыть" : "показать");
            case C_IGNITION:
                return label + ": " + (rule.bool("on", true) ? "включено" : "выключено");
            case C_SCREEN:
                return label + ": " + (rule.bool("on", true) ? "включён" : "выключен");
            case A_SET_VAR:
                return label + ": " + rule.string("name", "var") + " = "
                        + rule.string("value", "") + (rule.bool("global", false) ? " (глоб.)" : "");
            case A_CHANGE_VAR:
                return label + ": " + rule.string("name", "var") + " += "
                        + rule.string("delta", "1");
            case A_COPY_VAR:
                return label + ": " + rule.string("from", "var") + " → "
                        + rule.string("to", "var");
            case A_IF:
                return label + ": условий " + countRules(rule, "conditions");
            case A_REPEAT:
                return label + ": " + rule.integer("count", 2) + " раз";
            case A_WAIT_UNTIL:
                return label + ": до " + rule.integer("timeoutMs", 10000) + " мс";
            case A_RUN_SCENARIO:
                return label + ": " + rule.string("title", rule.string("id", ""));
            case A_SET_AC:
            case A_SET_RECIRC:
            case A_SET_REAR_DEFROST:
            case A_SET_WINDSHIELD_HEAT:
            case A_CLIMATE:
            case A_NAVFIX:
            case A_TTL65:
                return label + ": " + (rule.bool("on", true) ? "включить" : "выключить");
            case A_SET_VENT:
            case A_SET_DRIVE:
            case A_SET_REGEN:
                return label + ": " + rule.string("label", rule.string("value", ""));
            case A_SET_WINDOW:
                return label + ": " + rule.string("window", "все") + " "
                        + rule.integer("position", 0) + "%";
            case T_DOOR:
            case C_DOOR:
                return label + ": " + doorLabel(rule.string("door", "driver"))
                        + (rule.bool("open", true) ? " открыта" : " закрыта");
            case T_APP_CLOSE:
            case T_APP_RUN:
                return label + ": " + appLabel(c, rule.string("package", ""));
            case T_WIFI_SSID:
            case C_WIFI_SSID:
                return label + ": " + rule.string("ssid", "");
            case T_STEERING:
                return label + ": " + rule.string("label", rule.string("code", ""));
            case C_SCENARIO_RUNNING:
                return label + ": " + rule.string("title", rule.string("id", ""));
            case A_OPEN_COMPONENT:
                return label + ": " + rule.string("component", rule.string("package", ""));
            case A_CLOSE_APP:
                return label + ": " + appLabel(c, rule.string("package", ""));
            case A_SPEAK:
                return label + ": " + rule.string("text", "");
            case A_OPEN_SETTINGS:
                return label + ": " + rule.string("label", rule.string("screen", ""));
            case A_STATUS_ICON:
                return label + ": " + rule.string("label", rule.string("icon", ""))
                        + (rule.bool("on", true) ? " вкл" : " выкл");
            case A_SCREENSHOT:
                return label;
            case A_LOCK_DOORS:
            case A_RVC:
            case A_SERVICE_MODE:
                return label + ": " + (rule.bool("on", true) ? "включить" : "выключить");
            case A_ENABLE_SCENARIO:
                return label + ": " + rule.string("title", rule.string("id", ""))
                        + (rule.bool("on", true) ? " вкл" : " выкл");
            case T_WEEKDAY:
            case C_WEEKDAY:
                return label + ": " + rule.string("days", "");
            case A_OVERLAY:
                return label + ": " + rule.string("label", rule.string("key", ""))
                        + (rule.bool("on", true) ? " вкл" : " выкл");
            case A_CALL_STATUS_ICONS:
                return label + ": " + (rule.bool("on", true) ? "скрывать" : "показывать");
            default:
                return label;
        }
    }

    private static String doorLabel(String door) {
        switch (door == null ? "" : door) {
            case "passenger":
                return "передняя правая";
            case "rearLeft":
                return "задняя левая";
            case "rearRight":
                return "задняя правая";
            case "any":
                return "любая";
            case "driver":
            default:
                return "водительская";
        }
    }

    private static int countRules(ScenarioRule rule, String key) {
        try {
            org.json.JSONArray array = rule.params.optJSONArray(key);
            return array == null ? 0 : array.length();
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String appLabel(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return "не выбрано";
        try {
            PackageManager pm = c.getPackageManager();
            return pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString();
        } catch (Throwable t) {
            return pkg;
        }
    }
}
