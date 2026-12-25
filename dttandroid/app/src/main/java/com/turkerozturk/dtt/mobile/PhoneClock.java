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

/** The per-profile clock is independent until the user explicitly accepts a hand-off. */
final class PhoneClock {
    final Journal journal;
    final String device;
    final String zone;
    private final String key;
    boolean enabled;

    PhoneClock(Journal journal) {
        this.journal = journal;
        key = "handoff/" + journal.profile;
        JSONObject settings = journal.vault.get(key);
        zone = journal.zone().getId();
        enabled = settings.optBoolean("enabled");
        device = settings.optString("device", UUID.randomUUID().toString());
        if (!settings.has("device")) enable(enabled);
    }

    void enable(boolean on) {
        journal.vault.put(key, obj("device", device, "enabled", on));
        enabled = on;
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
        JSONObject request = obj("device", device, "since", start(now), "now", now, "zone", zone);
        if (receipt != null) {
            set(request, "receipt", receipt);
            set(request, "saved", saved);
        }
        return request;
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
                            e.optLong("intervalEnd", e.optLong("start") + e.optLong("seconds") * 1000) > since)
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
