package com.ex2tools.iv.scenarios;

import org.json.JSONException;
import org.json.JSONObject;

/** Один триггер, условие или действие сценария. */
public final class ScenarioRule {

    public final String type;
    public final JSONObject params;

    public ScenarioRule(String type) {
        this(type, new JSONObject());
    }

    public ScenarioRule(String type, JSONObject params) {
        this.type = type == null ? "" : type;
        this.params = params == null ? new JSONObject() : params;
    }

    public String string(String key, String fallback) {
        return params.optString(key, fallback);
    }

    public int integer(String key, int fallback) {
        return params.optInt(key, fallback);
    }

    public boolean bool(String key, boolean fallback) {
        return params.optBoolean(key, fallback);
    }

    public JSONObject toJson() {
        try {
            JSONObject out = new JSONObject();
            out.put("type", type);
            out.put("params", new JSONObject(params.toString()));
            return out;
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    public static ScenarioRule fromJson(JSONObject in) {
        if (in == null) return null;
        String type = in.optString("type", "");
        if (type.isEmpty()) return null;
        JSONObject params = in.optJSONObject("params");
        return new ScenarioRule(type, params == null ? new JSONObject() : params);
    }
}
