package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

final class Catalog {
    static final class Topic {
        final String id, title, path, key;
        Topic(String id, String title, String path) {
            this.id = id;
            this.title = title;
            this.path = path;
            this.key = fold(title + " " + path + " #" + id);
        }
    }

    final Map<String,String> groups = new LinkedHashMap<>(), categories = new LinkedHashMap<>();
    final Map<String, Topic> topics = new LinkedHashMap<>();
    final long updated;

    Catalog(JSONObject data) {
        updated = data.optLong("at");
        each(data.optJSONArray("groups"), g -> groups.put(g.optString("id"), g.optString("name")));
        each(data.optJSONArray("categories"), c -> categories.put(c.optString("id"),
                groups.getOrDefault(c.optString("groupId"), "—") + "  /  " + c.optString("name")));
        each(data.optJSONArray("topics"), t -> {
            String id = t.optString("id");
            topics.put(id, new Topic(id, t.optString("name"), categories.getOrDefault(t.optString("categoryId"), "—")));
        });
    }

    String name(String id) {
        Topic t = topics.get(id);
        return t == null ? "Konu #" + id : t.title;
    }

    private static void each(JSONArray rows, Consumer<JSONObject> action) {
        if (rows != null) for (int n = 0; n < rows.length(); n++) action.accept(rows.optJSONObject(n));
    }

    static String fold(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('ı','i');
    }

    static boolean matches(String key, String[] terms) {
        for (String term : terms) if (!key.contains(term)) return false;
        return true;
    }
}
