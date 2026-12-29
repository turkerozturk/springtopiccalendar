package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.*;

import static com.turkerozturk.dtt.mobile.Json.*;

/** Portable layout. Never interpret a foreign topic number as a local topic. */
final class FavoriteBackup {
    static final int LIMIT = 4 * 1024 * 1024;
    private static final String FORMAT = "dtt-favorites";
    private final JSONObject layout;
    private final JSONArray mapped = new JSONArray();
    private final Set<String> used = new HashSet<>();
    final List<String> skipped = new ArrayList<>();
    final List<String> matched = new ArrayList<>();
    final List<String> moved = new ArrayList<>();

    static JSONObject export(Favorites favorites, Catalog catalog) {
        JSONObject data = favorites.data();
        JSONArray rows = data.optJSONArray("tiles");
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            Catalog.Topic t = catalog.topics.get(row.optString("id"));
            if (t == null) throw Issue.CATALOG_INCOMPLETE.invalid();
            row.remove("id");
            set(row, "title", t.title);
            set(row, "path", t.path);
        }
        return obj("format", FORMAT, "version", 1, "layout", data);
    }

    static String key(String value) {
        return Normalizer.normalize(value.trim(), Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static void check(JSONObject data, String name, int low, int high) {
        Object v = data.opt(name);
        if (!(v instanceof Number n) || n.doubleValue() != n.intValue() || n.intValue() < low || n.intValue() > high)
            throw Issue.LAYOUT_INVALID.invalid();
    }

    private static String text(JSONObject row, String name, int length) {
        if (!(row.opt(name) instanceof String s) || s.length() > length) throw Issue.LAYOUT_INVALID.invalid();
        return s;
    }

    static Map<String,List<Catalog.Topic>> index(Catalog catalog) {
        Map<String,List<Catalog.Topic>> result = new HashMap<>();
        for (var t : catalog.topics.values()) result.computeIfAbsent(key(t.title), k -> new ArrayList<>()).add(t);
        return result;
    }

    FavoriteBackup(JSONObject input, Catalog catalog) { this(input,index(catalog)); }

    FavoriteBackup(JSONObject input, Map<String,List<Catalog.Topic>> index) {
        layout = input.optJSONObject("layout");
        if (!FORMAT.equals(input.optString("format")) || layout == null || !(layout.opt("icons") instanceof Boolean))
            throw Issue.LAYOUT_INVALID.invalid();
        check(input, "version", 1, 1);
        check(layout, "font", 14, 32);
        check(layout, "columns", 1, Favorites.MAX_SPAN);
        check(layout, "order", Favorites.ADDED, Favorites.MANUAL);
        check(layout, "background", -16777216, -1);
        JSONArray rows = layout.optJSONArray("tiles");
        if (rows == null || rows.length() > 10000) throw Issue.LAYOUT_INVALID.invalid();
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || !(row.opt("icon") instanceof Boolean)) throw Issue.LAYOUT_INVALID.invalid();
            check(row, "added", 1, 1000000000);
            check(row, "w", 0, Favorites.MAX_SPAN);
            check(row, "h", 0, Favorites.MAX_SPAN);
            check(row, "color", -16777216, -1);
            text(row, "symbol", 32);
            text(row, "label", 80);
            String title = text(row, "title", 2048), path = text(row, "path", 8192);
            if (title.trim().isEmpty()) throw Issue.LAYOUT_INVALID.invalid();
            List<Catalog.Topic> matches = index.getOrDefault(key(title), Collections.emptyList());
            Catalog.Topic found = null;
            if (matches.size() == 1) found = matches.get(0);
            else for (var t : matches) if (key(t.path).equals(key(path))) {
                if (found != null) { found = null; break; }
                found = t;
            }
            if (found == null || !used.add(found.id)) { skipped.add(title); continue; }
            if (!key(found.path).equals(key(path))) moved.add(title + " → " + found.path);
            // Copy only the supported fields through Tile rather than saving arbitrary input.
            matched.add(found.title + "  ·  #" + found.id);
            mapped.put(new Favorites.Tile(found.id, row.optInt("added"), row).json());
        }
    }

    boolean sameTargets(FavoriteBackup other) {
        return mapped.toString().equals(other.mapped.toString()) && moved.equals(other.moved);
    }

    int count() { return mapped.length(); }

    Favorites asNew() {
        if (count() == 0 && layout.optJSONArray("tiles").length() == 0) return Favorites.restored(layout);
        return restore(null, false);
    }

    Favorites restore(Favorites current, boolean keepOther) {
        if (count() == 0) throw Issue.LAYOUT_INVALID.invalid();
        JSONArray rows = new JSONArray();
        int last = 0;
        for (int i = 0; i < count(); i++) {
            JSONObject row = mapped.optJSONObject(i);
            rows.put(row);
            last = Math.max(last, row.optInt("added"));
        }
        if (keepOther) {
            JSONArray old = current.data().optJSONArray("tiles");
            List<JSONObject> kept = new ArrayList<>();
            for (int i = 0; i < old.length(); i++) {
                JSONObject row = old.optJSONObject(i);
                if (!used.contains(row.optString("id"))) kept.add(row);
            }
            // Keep both the manual sequence and the relative addition order of retained favorites.
            List<JSONObject> sorted = new ArrayList<>(kept);
            sorted.sort(Comparator.comparingInt(row -> row.optInt("added")));
            for (var row : sorted) set(row, "added", ++last);
            for (var row : kept) rows.put(row);
        }
        return Favorites.restored(obj("columns", layout.optInt("columns"), "font", layout.optInt("font"),
                "background", layout.optInt("background"), "order", layout.optInt("order"),
                "icons", layout.optBoolean("icons"), "tiles", rows));
    }
}
