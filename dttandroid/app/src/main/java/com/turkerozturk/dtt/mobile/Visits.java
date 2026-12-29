package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.HashSet;
import java.util.Set;
import static com.turkerozturk.dtt.mobile.Json.*;

/** Store transitions, never a GPS trail. State and its outgoing edit commit together. */
final class Visits {
    static volatile long catalogGeneration;
    static final int DEFAULT_RADIUS = 100;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-dd-MM HH:mm:ss", Locale.ROOT);

    static JSONObject settings(Journal j) { return j.vault.get("geo/" + j.profile); }

    static int radius(JSONObject place, JSONObject prefs) {
        int r = place.optInt("radius");
        return r >= 10 && r <= 50000 ? r : prefs.optInt("radius", DEFAULT_RADIUS);
    }

    static boolean inside(boolean wasInside, double meters, int radius, double accuracy) {
        // Do not let a fix straddling the edge toggle a visit.
        double margin = Math.max(accuracy, Math.min(10, radius * .1));
        return wasInside ? meters <= radius + margin : meters + margin <= radius;
    }

    interface Distance { double meters(double latitude, double longitude); }

    private final Journal journal;
    private Catalog catalog;
    private final JSONObject prefs;
    private final String stateKey;
    private long lastFix;
    // Only the IDs inferred from the most recent usable fix, never persisted.
    private Set<String> context;

    Set<String> places(long elapsed) {
        long age = elapsed - lastFix;
        return lastFix > 0 && age >= 0 && age <= Math.max(90000L, prefs.optInt("seconds",60)*2000L)
                ? context : null;
    }
    private final String session = java.util.UUID.randomUUID().toString();

    Visits(Journal journal, Catalog catalog, JSONObject prefs) {
        this.journal = journal;
        this.catalog = catalog;
        this.prefs = prefs;
        stateKey = "visits/" + journal.profile;
    }

    void refresh(Catalog latest) { catalog = latest; context = null; }

    static void disable(Journal journal) {
        journal.vault.atomic(() -> {
            JSONObject p = settings(journal);
            set(p, "on", false);
            journal.vault.put("geo/" + journal.profile, p);
            journal.vault.put("visits/" + journal.profile, null);
        });
    }

    void gap() { lastFix = 0; }

    boolean accept(long now, long elapsed, float accuracy, Distance distance) {
        if (elapsed <= lastFix || !(accuracy > 0 && accuracy <= prefs.optInt("accuracy", 50))) return false;
        JSONObject selected = prefs.optJSONObject("selected");
        if (catalog.places == null || selected == null || !prefs.optBoolean("on")) return false;
        boolean continuous = lastFix > 0 && elapsed - lastFix <= Math.max(300000L, prefs.optInt("seconds", 60) * 3000L);
        boolean[] changed = {false};
        Set<String> here = new HashSet<>();
        context = null;
        Vault vault = journal.vault;
        vault.atomic(() -> {
            if (!journal.profile.equals(Journal.active(vault)) || !settings(journal).optBoolean("on")) return;
            JSONObject states = vault.get(stateKey);
            boolean dirty = false;
            boolean known = false, uncertain = false;
            var time = Instant.ofEpochMilli(now).atZone(journal.zone());
            String date = time.toLocalDate().toString();
            for (String id : Journal.keys(selected)) {
                JSONObject p = catalog.places.optJSONObject(id);
                Catalog.Topic topic = catalog.topics.get(id);
                if (!selected.optBoolean(id)) continue;
                if (p == null || topic == null) { uncertain = true; continue; }
                int radius = radius(p, prefs);
                double lat = p.optDouble("latitude"), lon = p.optDouble("longitude");
                if (!(Math.abs(lat) <= 90 && Math.abs(lon) <= 180)) { uncertain = true; continue; }
                double meters = distance.meters(lat, lon);
                if (!Double.isFinite(meters)) { uncertain = true; continue; }
                String boundary = lat + "/" + lon + "/" + radius;
                JSONObject old = states.optJSONObject(id);
                if (old != null && !boundary.equals(old.optString("boundary"))) {
                    states.remove(id);
                    old = null;
                    dirty = true;
                }
                boolean within = inside(old != null, meters, radius, accuracy);
                known = true;
                if (within) here.add(id);
                else if (inside(true, meters, radius, accuracy)) uncertain = true;
                boolean timed = old != null && continuous && session.equals(old.optString("session"));
                if (within && old != null && !timed && old.has("session")) {
                    old.remove("session");
                    dirty = true;
                }
                if (within == (old != null)) continue;
                String note = STAMP.format(time) + (within ? " went " : " left ") + topic.title.replaceAll("\\R", " ");
                if (within) {
                    set(states, id, obj("boundary", boundary, "start", elapsed, "session", session, "at", STAMP.format(time)));
                } else {
                    if (timed) {
                        long s = (elapsed - old.optLong("start")) / 1000;
                        note += String.format(Locale.ROOT, "\nduration: %02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
                    }
                    states.remove(id);
                }
                journal.edit(date, id, Journal.version(journal.day(date).optJSONObject(id)), obj("kind", "VISIT", "note", note));
                dirty = changed[0] = true;
            }
            if (dirty) vault.put(stateKey, states);
            if (!here.isEmpty() || (known && !uncertain)) context = here;
        });
        lastFix = elapsed;
        return changed[0];
    }
}
