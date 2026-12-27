package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.UUID;

import static com.turkerozturk.dtt.mobile.Json.*;

/** Opt-in shared time and manual transfers are scoped to a single paired profile. */
final class PhoneClock {
    final Journal journal;
    final String device;
    final String zone;
    private final String key;
    boolean enabled, shared;

    PhoneClock(Journal journal) {
        this.journal = journal;
        key = "handoff/" + journal.profile;
        JSONObject settings = journal.vault.get(key);
        zone = journal.zone().getId();
        enabled = settings.optBoolean("enabled");
        shared = settings.optBoolean("shared");
        device = settings.optString("device", UUID.randomUUID().toString());
        if (!settings.has("device")) enable(enabled);
    }

    void enable(boolean on) {
        journal.vault.put(key, obj("device", device, "enabled", on, "shared", shared));
        enabled = on;
    }

    void share(boolean on) {
        journal.vault.put(key, obj("device", device, "enabled", enabled, "shared", on));
        shared = on;
    }

    static boolean sharing(Journal journal) {
        return journal.vault.get("handoff/" + journal.profile).optBoolean("shared");
    }

    String code() { return device.substring(0, 8).toUpperCase(Locale.ROOT); }
    long start(long now) { return Journal.idleStart(journal.clock(), now, journal.zone()); }
    JSONObject cached() { return journal.vault.get("last-clock/" + journal.profile); }

    // Only the last observed server instant is cached. Never extrapolate an unconfirmed change.
    static void cache(Journal j, JSONObject snapshot) {
        if (snapshot == null || !snapshot.has("now") || !snapshot.has("recordedUntil")) return;
        String key = "last-clock/" + j.profile;
        j.vault.atomic(() -> {
            if (!j.config().has("database") || !j.zone().getId().equals(snapshot.optString("zone"))) return;
            JSONObject last = j.vault.get(key);
            if (last.optLong("now") > snapshot.optLong("now")) return;
            if (last.optLong("since") == snapshot.optLong("since")
                    && last.optLong("recordedUntil") == snapshot.optLong("recordedUntil")
                    && snapshot.optLong("now") - last.optLong("now") < 60_000) return;
            j.vault.put(key, snapshot);
        });
    }

    JSONObject contact(long now, String receipt, boolean saved) {
        JSONObject request = obj("device", device, "since", start(now), "now", now, "zone", zone, "shared", shared);
        if (receipt != null) {
            set(request, "receipt", receipt);
            set(request, "saved", saved);
        }
        return request;
    }

    enum Follow { SAME, UPDATED, LOCAL, PAUSED, OVERLAP, SKEW, STALE }

    static boolean recent(JSONObject web, long now) {
        return web != null && web.optLong("now") >= now - 10_000 && web.optLong("now") <= now + 10_000;
    }

    // Only follow a live response for the same profile and the same local clock.
    Follow follow(JSONObject web, long expected, long now) {
        if (!shared || web == null || !zone.equals(web.optString("zone")) || !web.has("recordedUntil"))
            return Follow.STALE;
        long read = web.optLong("now"), since = web.optLong("since");
        if (!recent(web, now)) return Follow.SKEW;
        if (since <= 0) return Follow.PAUSED;
        if (since > now || since > read) return Follow.SKEW;
        if (since < web.optLong("recordedUntil")) return Follow.OVERLAP;
        synchronized (journal.vault) {
            if (!sharing(journal) || !journal.profile.equals(Journal.active(journal.vault))
                    || !device.equals(journal.vault.get(key).optString("device"))
                    || !zone.equals(journal.zone().getId()) || start(now) != expected
                    || cached().optLong("now") > read) return Follow.STALE;
            JSONObject current = journal.clock();
            if (since < current.optLong("recordedUntil")) return Follow.LOCAL;
            if (since == expected) {
                if (!current.optBoolean("transferred")) {
                    set(current, "since", since);
                    set(current, "transferred", true);
                    journal.vault.put("clock/" + journal.profile, current);
                }
                return Follow.SAME;
            }
            try {
                adopt(web, expected, now);
                return Follow.UPDATED;
            } catch (IllegalStateException changed) {
                if (Issue.find(changed.getMessage()) == Issue.IDLE_OVERLAP) return Follow.LOCAL;
                if (Issue.find(changed.getMessage()) == Issue.CLOCK_CHANGED) return Follow.STALE;
                throw changed;
            }
        }
    }

    long manualStart(String text, boolean yesterday, long now) {
        try {
            String value = text.trim();
            LocalTime time = LocalTime.parse(value, DateTimeFormatter.ofPattern("HH:mm[:ss]", Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT));
            var z = journal.zone();
            LocalDate date = Instant.ofEpochMilli(now).atZone(z).toLocalDate();
            LocalDateTime local = LocalDateTime.of(yesterday ? date.minusDays(1) : date, time);
            var offsets = z.getRules().getValidOffsets(local);
            if (offsets.size() != 1) throw Issue.IDLE_TIME.invalid();
            long instant = local.toInstant(offsets.get(0)).toEpochMilli();
            if (instant > now) throw Issue.IDLE_TIME.invalid();
            return instant;
        } catch (java.time.DateTimeException invalid) { throw Issue.IDLE_TIME.invalid(); }
    }

    void adopt(JSONObject snapshot, long expected, long now) {
        if (snapshot == null || !zone.equals(snapshot.optString("zone")) || !snapshot.has("recordedUntil"))
            throw Issue.CLOCK_CHANGED.state();
        long since = snapshot.optLong("since");
        if (since <= 0 || since > now || since > snapshot.optLong("now")) throw Issue.CLOCK_CHANGED.state();
        if (since < snapshot.optLong("recordedUntil")) throw Issue.IDLE_OVERLAP.state();
        journal.vault.atomic(() -> {
            if (!journal.profile.equals(Journal.active(journal.vault)) || !zone.equals(journal.zone().getId())
                    || start(now) != expected) throw Issue.CLOCK_CHANGED.state();
            JSONObject clock = journal.clock();
            if (since < clock.optLong("recordedUntil") || since < cached().optLong("recordedUntil"))
                throw Issue.IDLE_OVERLAP.state();
            // This also covers entries saved in an earlier app version, before recordedUntil existed.
            for (var item : journal.pending()) {
                var edits = item.slot.optJSONArray("queue");
                for (int i = 0; i < edits.length(); i++) {
                    var e = edits.optJSONObject(i);
                    if ("ADD".equals(e.optString("kind")) &&
                            Journal.endOf(e) > since)
                        throw Issue.IDLE_OVERLAP.state();
                }
            }
            set(clock, "since", since);
            set(clock, "transferred", true);
            clock.remove("lastAlarm");
            journal.vault.put("clock/" + journal.profile, clock);
        });
    }
}
