package com.ex2tools.iv.scenarios;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Пользовательский сценарий: триггеры, условия и действия. */
public final class Scenario {

    public String id;
    public String name;
    public boolean enabled;
    public String conditionMode = "AND";
    public final List<ScenarioRule> triggers = new ArrayList<>();
    public final List<ScenarioRule> conditions = new ArrayList<>();
    public final List<ScenarioRule> actions = new ArrayList<>();

    public Scenario(String name) {
        this.id = UUID.randomUUID().toString();
        this.name = name == null || name.trim().isEmpty() ? "Новый сценарий" : name.trim();
        this.enabled = true;
    }

    private Scenario(String id, String name, boolean enabled) {
        this.id = id == null || id.isEmpty() ? UUID.randomUUID().toString() : id;
        this.name = name == null || name.trim().isEmpty() ? "Новый сценарий" : name.trim();
        this.enabled = enabled;
    }

    public Scenario duplicate() {
        Scenario copy = new Scenario(null, name + " (копия)", enabled);
        copy.conditionMode = conditionMode;
        copy.triggers.addAll(copyRules(triggers));
        copy.conditions.addAll(copyRules(conditions));
        copy.actions.addAll(copyRules(actions));
        return copy;
    }

    private static List<ScenarioRule> copyRules(List<ScenarioRule> source) {
        List<ScenarioRule> out = new ArrayList<>();
        for (ScenarioRule rule : source) {
            try {
                out.add(new ScenarioRule(rule.type, new JSONObject(rule.params.toString())));
            } catch (JSONException ignored) {
            }
        }
        return out;
    }

    public JSONObject toJson() {
        try {
            JSONObject out = new JSONObject();
            out.put("id", id);
            out.put("name", name);
            out.put("enabled", enabled);
            out.put("conditionMode", conditionMode);
            out.put("triggers", rulesToJson(triggers));
            out.put("conditions", rulesToJson(conditions));
            out.put("actions", rulesToJson(actions));
            return out;
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    public static Scenario fromJson(JSONObject in) {
        if (in == null) return null;
        String id = in.optString("id", "");
        String name = in.optString("name", "");
        if (name.trim().isEmpty()) return null;
        Scenario scenario = new Scenario(id, name, in.optBoolean("enabled", true));
        scenario.conditionMode = "OR".equalsIgnoreCase(in.optString("conditionMode", "AND"))
                ? "OR" : "AND";
        scenario.triggers.addAll(rulesFromJson(in.optJSONArray("triggers")));
        scenario.conditions.addAll(rulesFromJson(in.optJSONArray("conditions")));
        scenario.actions.addAll(rulesFromJson(in.optJSONArray("actions")));
        return scenario;
    }

    private static JSONArray rulesToJson(List<ScenarioRule> rules) {
        JSONArray out = new JSONArray();
        for (ScenarioRule rule : rules) {
            if (rule != null) out.put(rule.toJson());
        }
        return out;
    }

    private static List<ScenarioRule> rulesFromJson(JSONArray array) {
        List<ScenarioRule> out = new ArrayList<>();
        if (array == null) return out;
        for (int i = 0; i < array.length(); i++) {
            ScenarioRule rule = ScenarioRule.fromJson(array.optJSONObject(i));
            if (rule != null) out.add(rule);
        }
        return out;
    }
}
