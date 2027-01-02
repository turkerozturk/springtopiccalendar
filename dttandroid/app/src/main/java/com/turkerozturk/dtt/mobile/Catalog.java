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
        final String id, title, path, key, titleKey;
        Topic(String id, String title, String path) {
            this.id = id;
            this.title = title;
            this.path = path;
            this.titleKey = fold(title);
            this.key = titleKey + " " + fold(path) + " #" + id;
        }
    }

    final Map<String,String> groups = new LinkedHashMap<>(), categories = new LinkedHashMap<>();
    final Map<String, Topic> topics = new LinkedHashMap<>();
    final Map<String, JSONObject> foods = new LinkedHashMap<>();
    final JSONObject mealLabels, emoji, places;
    final Map<String,String> categoryNames = new LinkedHashMap<>();
    final Map<String,String> categoryOf = new LinkedHashMap<>(), groupOf = new LinkedHashMap<>();
    final Map<String,java.util.Set<String>> tags = new LinkedHashMap<>();
    final JSONArray goals;
    final boolean hasTags;
    final boolean foodCatalog;
    final long updated;
    final boolean unavailable;
    final String diagnostic;

    Catalog(JSONObject data) {
        JSONObject reports = data.optJSONObject("reports");
        goals = reports == null ? null : reports.optJSONArray("goals");
        JSONObject assigned = reports == null ? null : reports.optJSONObject("tags");
        hasTags = assigned != null;
        if (hasTags) for (String id : Journal.keys(assigned)) {
            JSONArray list = assigned.optJSONArray(id);
            if (list == null) continue;
            var values = new java.util.TreeSet<String>();
            for (int n=0; n<list.length(); n++) values.add(list.optString(n));
            tags.put(id, values);
        }
        places = data.optJSONObject("places");
        emoji = data.optJSONObject("emoji");
        updated = data.optLong("at");
        diagnostic = data.optString("diagnostic");
        unavailable = data.optBoolean("unavailable");
        each(data.optJSONArray("groups"), g -> groups.put(g.optString("id"), g.optString("name")));
        each(data.optJSONArray("categories"), c -> {
            groupOf.put(c.optString("id"),c.optString("groupId"));
            categoryNames.put(c.optString("id"),c.optString("name"));
            categories.put(c.optString("id"),groups.getOrDefault(c.optString("groupId"), "—") + "  /  " + c.optString("name"));
        });
        each(data.optJSONArray("topics"), t -> {
            String id = t.optString("id");
            categoryOf.put(id,t.optString("categoryId"));
            topics.put(id, new Topic(id, t.optString("name"), categories.getOrDefault(t.optString("categoryId"), "—")));
        });
        JSONObject nutrients = data.optJSONObject("foods");
        foodCatalog = nutrients != null;
        mealLabels = data.optJSONObject("mealLabels");
        if (nutrients != null) for (String id : Journal.keys(nutrients)) {
            JSONObject facts = nutrients.optJSONObject(id);
            if (facts != null && topics.containsKey(id)) foods.put(id, facts);
        }
        JSONObject drafts = data.optJSONObject("drafts");
        if (drafts != null) for (String id : Journal.keys(drafts)) {
            if (!id.startsWith("-")) continue;
            JSONObject draft = drafts.optJSONObject(id), fields = draft.optJSONObject("fields");
            String path = fields == null ? null : categories.get(fields.optString("categoryId"));
            if (fields != null) {
                categoryOf.put(id,fields.optString("categoryId"));
                var values = new java.util.TreeSet<String>();
                for (String tag : fields.optString("tags").split("\\r?\\n"))
                    if (!tag.trim().isEmpty()) values.add(tag.trim());
                tags.put(id,values);
                String description = fields.optString("description");
                if ("#food".equalsIgnoreCase(Food.first(description).trim()))
                    foods.put(id, TopicWizard.facts(description));
            }
            topics.put(id, new Topic(id, draft.optString("name"), path == null ? "Uncategorized" : path));
        }
    }

    static boolean match(Topic t, String[] terms, String prefix, boolean titles, String category) {
        if (!category.isEmpty() && !t.path.equals(category)) return false;
        if (!prefix.isEmpty()) return t.titleKey.startsWith(prefix);
        return matches(titles ? t.titleKey : t.key, terms);
    }

    private static void each(JSONArray rows, Consumer<JSONObject> action) {
        if (rows == null) return;
        for (int n = 0; n < rows.length(); n++) {
            JSONObject row = rows.optJSONObject(n);
            if (row != null && row.optLong("id") > 0) action.accept(row);
        }
    }

    private static final java.util.regex.Pattern MARKS = java.util.regex.Pattern.compile("\\p{M}+");

    static String fold(String text) {
        return MARKS.matcher(Normalizer.normalize(text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD))
                .replaceAll("").replace('ı','i');
    }

    static boolean matches(String key, String[] terms) {
        for (String term : terms) if (!key.contains(term)) return false;
        return true;
    }
}
