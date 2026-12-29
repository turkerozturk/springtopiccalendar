package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.turkerozturk.dtt.mobile.Json.obj;

/** A layout for one device and one server profile. Titles and entries stay in their own stores. */
final class Favorites {
    static final int ADDED = 0, ALPHABETICAL = 1, MANUAL = 2;
    static final int MAX_SPAN = 8;
    static final int[] COLORS = {
            0xff6641ad, 0xff087963, 0xff1864af, 0xffb71c51,
            0xffffc64d, 0xff90dca6, 0xff83d8ee, 0xffffab89,
            0xff27263b, 0xff476171, 0xffa6441b, 0xffbb3241,
            0xfff4f0ff, 0xffdbefea, 0xfff2f6f5, 0xffffffff
    };

    static final class Tile {
        final String id;
        final int added;
        int width, height, color;
        String label, symbol;
        boolean icon;

        Tile(String id, int added, JSONObject data) {
            this.id = id;
            this.added = added;
            width = bounded(data.optInt("w", 1), 0, MAX_SPAN);
            height = bounded(data.optInt("h", 1), 0, MAX_SPAN);
            color = data.optInt("color", COLORS[(added - 1) % 12]) | 0xff000000;
            label = data.optString("label");
            symbol = data.optString("symbol");
            icon = data.optBoolean("icon", true);
        }

        JSONObject json() {
            return obj("id", id, "added", added, "w", width, "h", height, "color", color,
                    "label", label, "symbol", symbol, "icon", icon);
        }
    }

    // Map iteration is manual order. Sort copies so other modes never destroy a custom order.
    private final Map<String, Tile> tiles = new LinkedHashMap<>();
    private int last;
    int columns, font, background, order;
    boolean icons;

    static ProfileDocument storage(Vault vault, String profile) {
        return new ProfileDocument(vault, "favorites", profile);
    }

    static Favorites load(Journal j) {
        synchronized (j.vault) {
            return read(j, storage(j.vault, j.profile));
        }
    }

    static Favorites read(Journal j, ProfileDocument document) {
        return new Favorites(document.read(), j.vault.get("aliases/" + j.profile));
    }

    private static int bounded(int n, int min, int max) { return Math.min(max, Math.max(min, n)); }

    private Favorites(JSONObject data, JSONObject aliases) {
        columns = bounded(data.optInt("columns", 3), 1, MAX_SPAN);
        font = bounded(data.optInt("font", 18), 14, 32);
        background = data.optInt("background", 0xffffffff) | 0xff000000;
        icons = data.optBoolean("icons", true);
        order = bounded(data.optInt("order"), ADDED, MANUAL);
        JSONArray rows = data.optJSONArray("tiles");
        if (rows == null) return;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject row = rows.optJSONObject(i);
            if (row == null || row.optLong("id") == 0) continue;
            String id = row.optString("id");
            if (id.startsWith("-")) id = aliases.optString(id, id);
            int added = Math.max(1, row.optInt("added", i + 1));
            last = Math.max(last, added);
            tiles.putIfAbsent(id, new Tile(id, added, row));
        }
    }

    void save(Journal j) { storage(j.vault, j.profile).replace(data()); }

    static Favorites restored(JSONObject data) { return new Favorites(data, obj()); }

    JSONObject data() {
        JSONArray rows = new JSONArray();
        for (Tile tile : tiles.values()) rows.put(tile.json());
        return obj("columns", columns, "font", font, "background", background,
                "icons", icons, "order", order, "tiles", rows);
    }

    boolean contains(String id) { return tiles.containsKey(id); }

    void add(String id) {
        if (!contains(id)) tiles.put(id, new Tile(id, ++last, obj()));
    }

    void remove(String id) { tiles.remove(id); }

    List<Tile> sorted(Catalog catalog, Locale locale) {
        List<Tile> result = new ArrayList<>(tiles.values());
        if (order == ADDED) result.sort(Comparator.comparingInt(t -> t.added));
        if (order == ALPHABETICAL) {
            Collator collator = Collator.getInstance(locale);
            collator.setStrength(Collator.PRIMARY);
            result.sort(Comparator.<Tile, String>comparing(t -> {
                Catalog.Topic topic = catalog.topics.get(t.id);
                return topic == null ? t.id : topic.title;
            }, collator).thenComparingInt(t -> t.added));
        }
        return result;
    }

    void swap(List<Tile> displayed, Tile first, Tile second) {
        List<Tile> copy = new ArrayList<>(displayed);
        Collections.swap(copy, copy.indexOf(first), copy.indexOf(second));
        tiles.clear();
        for (Tile tile : copy) tiles.put(tile.id, tile);
        order = MANUAL;
    }
}
