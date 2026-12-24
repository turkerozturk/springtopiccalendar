package com.turkerozturk.dtt.mobile;

import org.json.JSONException;
import org.json.JSONObject;

final class Json {
    static JSONObject parse(String value) {
        try { return new JSONObject(value); }
        catch (JSONException e) { throw new IllegalArgumentException(Issue.BAD_JSON.name(), e); }
    }

    static JSONObject obj(Object... pairs) {
        JSONObject data = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) set(data, (String) pairs[i], pairs[i + 1]);
        return data;
    }

    static void set(JSONObject data, String key, Object value) {
        try { data.put(key, value); }
        catch (JSONException e) { throw new IllegalArgumentException(e); }
    }
}
