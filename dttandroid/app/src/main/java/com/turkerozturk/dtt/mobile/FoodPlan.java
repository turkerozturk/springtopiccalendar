package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** A plan is local text, never a pending entry. Resolve complete names or explicit IDs only. */
final class FoodPlan {
    private static final Pattern DIVIDE = Pattern.compile("^(.+?)\\s+((?:[a-zA-Z]?\\s*)?[0-9.,][0-9a-zA-Z.,×+\\s]*)$");
    private static final Pattern ID = Pattern.compile("^#(-?[0-9]+)(?:\\s+(.*))?$");

    static final class Index {
        final Catalog catalog;
        final Map<String, List<String>> names = new HashMap<>();

        Index(Catalog catalog) {
            this.catalog = catalog;
            for (String id : catalog.foods.keySet()) {
                String key = Catalog.fold(catalog.topics.get(id).title.trim());
                names.computeIfAbsent(key, ignore -> new ArrayList<>()).add(id);
            }
        }

        String title(String id) {
            String name = catalog.topics.get(id).title.trim();
            return names.get(Catalog.fold(name)).size() == 1 ? name : "#" + id + " " + name;
        }

        List<String> matches(String name) {
            var explicit = ID.matcher(name);
            if (!explicit.matches()) return names.getOrDefault(Catalog.fold(name), java.util.Collections.emptyList());
            var topic = catalog.topics.get(explicit.group(1));
            List<String> ids = new ArrayList<>();
            if (topic != null && catalog.foods.containsKey(topic.id) && (explicit.group(2) == null ||
                    Catalog.fold(topic.title.trim()).equals(Catalog.fold(explicit.group(2).trim())))) ids.add(topic.id);
            return ids;
        }
    }

    static final class Line {
        final int number;
        final String raw;
        String name, amount, id;
        Food.Portion portion;
        boolean ambiguous;
        Line(int number, String raw, Index index) {
            this.number = number;
            this.raw = raw;
            String t = raw.trim();
            name = t;
            amount = "";
            // Prefer the longest exact title. A title may contain spaces and numbers.
            for (int i = Math.min(300, t.length() - 1); i > 0; i--) {
                if (!Character.isWhitespace(t.charAt(i))) continue;
                String part = t.substring(i + 1).trim();
                if (part.isEmpty()) continue;
                String candidate = t.substring(0, i).trim();
                var ids = index.matches(candidate);
                if (ids.isEmpty()) continue;
                name = candidate;
                amount = part;
                portion = Food.input(part);
                ambiguous = ids.size() > 1;
                if (!ambiguous) id = ids.get(0);
                return;
            }
            if (t.length() > 512) return;
            var split = DIVIDE.matcher(t);
            if (split.matches()) {
                name = split.group(1).trim();
                amount = split.group(2).trim();
                portion = Food.input(amount);
            }
        }
        boolean valid() { return id != null && portion != null; }
    }

    final String raw;
    final List<Line> lines = new ArrayList<>();
    final Food.Totals totals = new Food.Totals();
    final int invalid;

    FoodPlan(String raw, Index index) {
        this.raw = raw;
        int i = 0, errors = 0;
        for (String row : raw.split("\\r?\\n", -1)) {
            ++i;
            if (row.trim().isEmpty()) continue;
            var line = new Line(i, row, index);
            lines.add(line);
            if (line.valid()) totals.add(index.catalog.foods.get(line.id), line.portion);
            else errors++;
        }
        invalid = errors;
    }

    String replace(int number, String text) {
        String[] all = raw.split("\\r?\\n", -1);
        all[number - 1] = text;
        return String.join("\n", all);
    }

    Map<String, String> portions(int number) {
        Map<String, String> portions = new LinkedHashMap<>();
        for (Line line : lines) {
            if (number != 0 && line.number != number) continue;
            if (!line.valid()) throw Issue.FOOD_LINES.invalid();
            portions.merge(line.id, line.portion.expression, (first, next) -> first + "+" + next);
        }
        if (portions.isEmpty()) throw Issue.FOOD_LINES.invalid();
        return portions;
    }

    // Remove only the selected ingredient. Avoid changing the order of the remaining plan.
    String remaining(int number) {
        if (number == 0) return "";
        List<String> keep = new ArrayList<>();
        for (Line l : lines) if (l.number != number) keep.add(l.raw);
        return String.join("\n", keep);
    }

    static Food.Totals recorded(Catalog c, JSONObject day) {
        Food.Totals total = new Food.Totals();
        for (String id : Journal.keys(day)) {
            if (!c.foods.containsKey(id)) continue;
            JSONObject item = Journal.view(day.optJSONObject(id));
            if (item == null || item.optString("note").trim().isEmpty()) continue;
            total.add(c.foods.get(id), Food.read(item.optString("note")));
        }
        return total;
    }
}
