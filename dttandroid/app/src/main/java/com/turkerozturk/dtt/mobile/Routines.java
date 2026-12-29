package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static com.turkerozturk.dtt.mobile.Json.*;

/** One small index per server profile. The original board stays in its original document. */
final class Routines {
    static final String DEFAULT = "", OUTSIDE = "*";
    static final int EVERY_DAY = 127;
    static final int MAX_PAGES = 100;

    static final class Rule {
        final int days, start, end;
        final String place;
        static final Rule MANUAL = new Rule(EVERY_DAY, -1, -1, "");

        Rule(int days, int start, int end, String place) {
            if (days < 1 || days > EVERY_DAY || start < -1 || end < -1 || start >= 1440 || end >= 1440
                    || (start < 0) != (end < 0) || (start >= 0 && start == end)
                    || !(place.isEmpty() || OUTSIDE.equals(place) || place.matches("[1-9][0-9]{0,18}")))
                throw Issue.LAYOUT_INVALID.invalid();
            this.days = days;
            this.start = start;
            this.end = end;
            this.place = place;
        }

        JSONObject json() { return obj("days",days,"start",start,"end",end,"place",place); }

        // A Friday 22:00–02:00 routine is still a Friday routine on Saturday at 01:59.
        int score(LocalDateTime now, Set<String> inside) {
            if (!place.isEmpty() && (inside == null ||
                    !(OUTSIDE.equals(place) ? inside.isEmpty() : inside.contains(place)))) return 0;
            int minute = now.getHour()*60 + now.getMinute();
            if (start >= 0) {
                if (start < end) {
                    if (minute < start || minute >= end) return 0;
                } else if (minute < end) now = now.minusDays(1);
                else if (minute < start) return 0;
            }
            if ((days & (1 << (now.getDayOfWeek().getValue()-1))) == 0) return 0;
            return (place.isEmpty() ? 0 : 4) + (start < 0 ? 0 : 2) + (days == EVERY_DAY ? 0 : 1);
        }
    }

    static final class Page {
        final String id, name;
        final Rule rule;
        Page(String id, String name, Rule rule) {
            this.id = id;
            this.name = name;
            this.rule = rule;
        }
    }

    private final Journal j;
    private final ProfileDocument index;
    private final List<Page> pages = new ArrayList<>();
    private String manual;
    private boolean auto;

    Routines(Journal journal) {
        j = journal;
        index = new ProfileDocument(j.vault, "routines", j.profile);
        JSONObject data = index.read();
        pages.add(new Page(DEFAULT, "", Rule.MANUAL));
        JSONArray rows = data.optJSONArray("pages");
        if (rows != null) for (int n=0; n<rows.length(); n++) {
            JSONObject row = rows.optJSONObject(n);
            String id = UUID.fromString(row.optString("key")).toString();
            pages.add(new Page(id, row.optString("name"), new Rule(row.optInt("days"),
                    row.optInt("start"), row.optInt("end"), row.optString("place"))));
        }
        auto = data.optBoolean("auto");
        if (data.has("manual") && find(data.optString("manual")) != null) manual = data.optString("manual");
    }

    List<Page> pages() { return Collections.unmodifiableList(pages); }
    boolean enabled() { return auto; }
    boolean following() { return auto && manual == null; }
    Page find(String id) {
        for (Page page : pages) if (page.id.equals(id)) return page;
        return null;
    }

    Page active(LocalDateTime now, Set<String> inside) {
        if (manual != null) return find(manual);
        Page best = pages.get(0);
        int score = 0;
        if (auto) for (Page page : pages) {
            int candidate = page.rule.score(now, inside);
            if (candidate > score) { best = page; score = candidate; }
        }
        return best;
    }

    Page neighbor(String id, int delta) {
        return pages.get(Math.floorMod(pages.indexOf(required(id)) + delta, pages.size()));
    }

    private Page required(String id) {
        Page page = find(id);
        if (page == null) throw Issue.EDIT_CHANGED.state();
        return page;
    }

    private void persist() {
        JSONArray rows = new JSONArray();
        for (Page page : pages) if (!page.id.isEmpty()) {
            JSONObject row = page.rule.json();
            set(row, "key", page.id);
            set(row, "name", page.name);
            rows.put(row);
        }
        JSONObject data = obj("pages", rows, "auto", auto);
        if (manual != null) set(data,"manual",manual);
        index.replace(data);
    }

    void select(String id) {
        manual = required(id).id;
        persist();
    }

    void automatic(boolean on) {
        auto = on;
        manual = null;
        persist();
    }

    private ProfileDocument layout(String id) {
        required(id);
        return id.isEmpty() ? Favorites.storage(j.vault, j.profile)
                : new ProfileDocument(j.vault, "routine-board", j.profile + "/" + id);
    }

    Favorites load(String id) {
        synchronized (j.vault) {
            return Favorites.read(j, layout(id));
        }
    }

    void save(String id, Favorites board) { layout(id).replace(board.data()); }

    boolean available(String name, String except) {
        if (name.isEmpty() || name.length() > 60 || name.chars().anyMatch(Character::isISOControl)) return false;
        for (Page page : pages) if (!page.id.equals(except) && page.name.equalsIgnoreCase(name)) return false;
        return true;
    }

    String unique(String name) {
        if (available(name, null)) return name;
        String base = name.substring(0, name.offsetByCodePoints(0, Math.min(26, name.codePointCount(0, name.length()))));
        for (int n=2; n<=MAX_PAGES+2; n++) if (available(base + " ("+n+")", null)) return base + " ("+n+")";
        throw Issue.LAYOUT_INVALID.invalid();
    }

    String add(String name, Rule rule, Favorites board) {
        String[] created = new String[1];
        j.vault.atomic(() -> {
            created[0] = insert(name,rule,board);
            select(created[0]);
        });
        return created[0];
    }

    // Caller commits the index and all layouts in one vault transaction.
    String insert(String name, Rule rule, Favorites board) {
        if (!available(name, null) || pages.size() > MAX_PAGES) throw Issue.LAYOUT_INVALID.invalid();
        String id = UUID.randomUUID().toString();
        pages.add(new Page(id, name, rule));
        save(id,board);
        return id;
    }

    void edit(String id, String name, Rule rule, boolean first) {
        if (id.isEmpty() || !available(name, id)) throw Issue.LAYOUT_INVALID.invalid();
        int i = pages.indexOf(required(id));
        pages.remove(i);
        pages.add(first ? 1 : i, new Page(id,name,rule));
        persist();
    }

    void remove(String id) {
        if (id.isEmpty()) throw Issue.EDIT_CHANGED.state();
        j.vault.atomic(() -> {
            layout(id).clear();
            pages.remove(required(id));
            if (id.equals(manual)) manual = null;
            persist();
        });
    }

    static void clear(Journal j) {
        for (String prefix : new String[]{"routine-board/", "routine-board-parts/"})
            for (String key : j.vault.keys(prefix + j.profile + "/")) j.vault.write(key, null);
        new ProfileDocument(j.vault, "routines", j.profile).clear();
    }
}
