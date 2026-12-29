package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

import static com.turkerozturk.dtt.mobile.Json.*;

/** A single page is also a v1 favorites file. Never export server-specific IDs or coordinates. */
final class RoutineTransfer {
    private static final String ALL = "dtt-routines";
    final List<Item> items = new ArrayList<>();
    final boolean batch;

    static JSONObject export(Routines pages, String id, Catalog catalog) {
        if (id != null) return one(pages, id, catalog);
        var rows = new JSONArray();
        int bytes = 0;
        for (var page : pages.pages()) {
            JSONObject data = one(pages,page.id,catalog);
            bytes += data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
            if (bytes > FavoriteBackup.LIMIT) throw Issue.TOO_LARGE.invalid();
            rows.put(data);
        }
        return obj("format", ALL, "version", 1, "pages", rows);
    }

    private static JSONObject one(Routines pages, String id, Catalog catalog) {
        var page = pages.find(id);
        if (page == null) throw Issue.EDIT_CHANGED.state();
        var data = FavoriteBackup.export(pages.load(id),catalog);
        JSONObject rule = page.rule.json();
        String place = page.rule.place;
        if (!place.isEmpty() && !place.equals(Routines.OUTSIDE)) {
            var t = catalog.topics.get(place);
            if (t == null) throw Issue.CATALOG_INCOMPLETE.invalid();
            set(rule, "place", obj("title",t.title,"path",t.path));
        }
        set(data,"routine",obj("name",page.name,"rule",rule));
        return data;
    }

    RoutineTransfer(JSONObject input, Catalog catalog) {
        batch = ALL.equals(input.optString("format"));
        var index = FavoriteBackup.index(catalog);
        if (!batch) items.add(new Item(input,catalog,index));
        else {
            JSONArray rows = input.optJSONArray("pages");
            if (input.optInt("version") != 1 || rows == null || rows.length()==0 || rows.length()>Routines.MAX_PAGES+1)
                throw Issue.LAYOUT_INVALID.invalid();
            for (int i=0;i<rows.length();i++) items.add(new Item(rows.optJSONObject(i),catalog,index));
        }
    }

    static final class Item {
        final FavoriteBackup plan;
        final String name;
        final Routines.Rule rule;
        final boolean lost, empty;
        Item(JSONObject data, Catalog catalog, java.util.Map<String,List<Catalog.Topic>> index) {
            if (data == null) throw Issue.LAYOUT_INVALID.invalid();
            plan = new FavoriteBackup(data,index);
            empty = data.optJSONObject("layout").optJSONArray("tiles").length()==0;
            JSONObject page = data.optJSONObject("routine");
            if (page == null) {
                if (data.has("routine")) throw Issue.LAYOUT_INVALID.invalid();
                name = "";
                rule = Routines.Rule.MANUAL;
                lost = false;
                return;
            }
            name = page.optString("name").trim();
            JSONObject r = page.optJSONObject("rule");
            if (name.length()>60 || name.chars().anyMatch(Character::isISOControl) || r == null)
                throw Issue.LAYOUT_INVALID.invalid();
            Object raw = r.opt("place");
            String place;
            if (raw instanceof JSONObject p) place = matchPlace(p,catalog);
            else if ("".equals(raw) || Routines.OUTSIDE.equals(raw)) place = (String)raw;
            else throw Issue.LAYOUT_INVALID.invalid();
            lost = place == null;
            // Dropping just the place condition would broaden a rule to every location.
            rule = lost ? Routines.Rule.MANUAL : new Routines.Rule(number(r,"days"),number(r,"start"),number(r,"end"),place);
        }
        boolean usable() { return empty || plan.count()>0; }
    }

    private static int number(JSONObject r, String key) {
        if (!(r.opt(key) instanceof Number n) || n.doubleValue()!=n.intValue()) throw Issue.LAYOUT_INVALID.invalid();
        return n.intValue();
    }

    private static String matchPlace(JSONObject ref, Catalog catalog) {
        if (catalog.places == null) return null;
        String title = FavoriteBackup.key(ref.optString("title")), path = FavoriteBackup.key(ref.optString("path"));
        String found = null;
        if (title.isEmpty()) return null;
        for (String id : Journal.keys(catalog.places)) {
            var t = catalog.topics.get(id);
            if (t != null && title.equals(FavoriteBackup.key(t.title)) && path.equals(FavoriteBackup.key(t.path))) {
                if (found != null) return null;
                found = id;
            }
        }
        return found;
    }

    int count() {
        int total = 0;
        for (var item : items) if (item.usable()) total++;
        return total;
    }

    boolean sameTargets(RoutineTransfer other) {
        if (items.size()!=other.items.size()) return false;
        for (int i=0;i<items.size();i++) {
            var first = items.get(i);
            var second = other.items.get(i);
            if (!first.plan.sameTargets(second.plan) || first.lost != second.lost
                    || !first.rule.place.equals(second.rule.place)) return false;
        }
        return true;
    }

    void append(Journal journal, String fallback, String singleName) {
        var pages = new Routines(journal);
        if (count()==0 || pages.pages().size()-1+count()>Routines.MAX_PAGES) throw Issue.LAYOUT_INVALID.invalid();
        journal.vault.atomic(() -> {
            String first = null;
            for (var item : items) if (item.usable()) {
                String title = batch ? pages.unique(item.name.isEmpty() ? fallback : item.name) : singleName;
                String id = pages.insert(title,item.rule,item.plan.asNew());
                if (first == null) first = id;
            }
            pages.select(first);
        });
    }
}
