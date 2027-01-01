package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.turkerozturk.dtt.mobile.Json.*;

/** Private, profile-local drafts. Only assign() writes to the ordinary outbox. */
final class Captures {
    private final Journal j;
    private final String prefix;

    Captures(Journal journal) {
        j = journal;
        prefix = "capture/" + j.profile + "/";
    }

    String create(long now) {
        String id = UUID.randomUUID().toString();
        String stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
                .format(Instant.ofEpochMilli(now).atZone(j.zone()));
        j.vault.put(prefix + id, obj("id", id, "at", now, "stamp", stamp, "files", obj()));
        return id;
    }

    private String ledger(long at) {
        return "phone-seen/" + j.profile + "/" + Math.floorDiv(at, 86400000L);
    }

    // Only provider keys go into the ledger. Keep them after assignment, but allow a
    // deliberately discarded draft to be imported again. Never enqueue during import.
    void excludeImported(List<PhoneEvents.Event> events) {
        Map<String,JSONObject> pages = new HashMap<>();
        events.removeIf(e -> pages.computeIfAbsent(ledger(e.at), j.vault::get).has(e.key));
    }

    int importEvents(Collection<PhoneEvents.Event> events, boolean includeLocation) {
        int[] added = {0};
        j.vault.atomic(() -> {
            Map<String,JSONObject> pages = new HashMap<>();
            for (PhoneEvents.Event e : events) {
                JSONObject page = pages.computeIfAbsent(ledger(e.at), j.vault::get);
                if (page.has(e.key)) continue;
                String id = create(e.at);
                JSONObject draft = get(id);
                set(draft, "eventKey", e.key);
                set(draft, "stamp", e.stamp);
                if (e.messageText) set(draft,"messageText",true);
                if (e.sequence>0) set(draft, "sequence", e.sequence);
                set(draft, "text", e.note(includeLocation));
                if (includeLocation && !e.gps.isEmpty()) set(draft, "gps", e.gps);
                j.vault.put(prefix + id, draft);
                set(page, e.key, true);
                added[0]++;
            }
            pages.forEach(j.vault::put);
        });
        return added[0];
    }

    void archiveChat(String label, byte[] bytes) {
        j.vault.atomic(() -> {
            String id = create(System.currentTimeMillis());
            JSONObject draft = get(id);
            set(draft,"text","WhatsApp · " + label);
            set(draft,"messageText",true);
            j.vault.put(prefix + id,draft);
            add(id,"WhatsApp.txt",bytes);
        });
    }

    boolean any() { return !j.vault.keys(prefix).isEmpty(); }

    List<JSONObject> list() {
        List<JSONObject> result = new ArrayList<>();
        for (String key : j.vault.keys(prefix)) result.add(j.vault.get(key));
        result.sort(Comparator.<JSONObject>comparingLong(row -> row.optLong("at")).reversed()
                .thenComparingInt(row -> row.optInt("sequence")));
        return result;
    }

    JSONObject get(String id) {
        JSONObject c = j.vault.get(prefix + id);
        if (!c.has("files")) throw Issue.EDIT_CHANGED.state();
        return c;
    }

    void update(String id, String field, String text) {
        j.vault.atomic(() -> {
            JSONObject c = get(id);
            set(c, field, text);
            j.vault.put(prefix + id, c);
        });
    }

    void add(String id, String name, byte[] data) {
        if (data.length == 0 || data.length > limit() || name.isEmpty() || name.length() > 255)
            throw Issue.TOO_LARGE.invalid();
        j.vault.atomic(() -> {
            JSONObject c = get(id);
            String file = UUID.randomUUID().toString();
            j.vault.write("file/" + file, data);
            set(c.optJSONObject("files"), file, obj("name", name, "size", data.length));
            j.vault.put(prefix + id, c);
        });
    }

    int limit() { return Math.min(8, j.config().optInt("limit", 8))*1024*1024; }

    void remove(String id, String file) {
        j.vault.atomic(() -> {
            JSONObject c = get(id), files = c.optJSONObject("files");
            for (String key : Journal.keys(files)) {
                if (file == null || file.equals(key)) {
                    j.vault.write("file/" + key, null);
                    files.remove(key);
                }
            }
            if (file == null && c.has("eventKey")) {
                String key = ledger(c.optLong("at"));
                JSONObject page = j.vault.get(key);
                page.remove(c.optString("eventKey"));
                j.vault.put(key, page.length() == 0 ? null : page);
            }
            j.vault.put(prefix + id, file == null ? null : c);
        });
    }

    static String join(String before, String after) {
        return before + (before.isEmpty() || before.endsWith("\n") || after.isEmpty() ? "" : "\n") + after;
    }

    void assign(String id, String topic) {
        assign(Collections.singleton(id), topic, null);
    }

    // Check every draft and enqueue all days under the same vault transaction. A failed
    // later day rolls back the earlier days, the new topic and the draft removals.
    void assign(Collection<String> ids, String topic, String newName) {
        if (ids.isEmpty() || (topic == null) == (newName == null)) throw Issue.EDIT_CHANGED.state();
        j.vault.atomic(() -> {
            List<JSONObject> rows = new ArrayList<>();
            for (String id : new LinkedHashSet<>(ids)) rows.add(get(id));
            // Keep source order when the export contains only minutes.
            rows.sort(Comparator.<JSONObject>comparingLong(row -> row.optLong("at"))
                    .thenComparingInt(row -> row.optInt("sequence")));
            String target = topic == null ? j.draft(newName) : j.canonical(topic);
            Map<String,StringBuilder> notes = new LinkedHashMap<>();
            Map<String,Long> first = new LinkedHashMap<>();
            Map<String,JSONObject> files = new LinkedHashMap<>();
            for (JSONObject row : rows) {
                String stamp = row.optString("stamp"), date = stamp.substring(0,10);
                first.putIfAbsent(date, row.optLong("at"));
                StringBuilder note = notes.computeIfAbsent(date, k -> new StringBuilder());
                if (note.length() > 0) note.append("\n\n");
                note.append(join(join(stamp, row.optString("gps")), row.optString("text")));
                if (note.length() > 65536) throw Issue.FOOD_LENGTH.invalid();
                JSONObject dayFiles = files.computeIfAbsent(date, k -> obj());
                JSONObject originals = row.optJSONObject("files");
                for (String key : Journal.keys(originals)) {
                    String name = originals.optJSONObject(key).optString("name");
                    set(dayFiles, key, obj("name", tripName(stamp, name)));
                }
            }
            for (String date : notes.keySet())
                j.enqueueCapture(date, target, notes.get(date).toString(), files.get(date), first.get(date));
            for (JSONObject row : rows) j.vault.put(prefix + row.optString("id"), null);
        });
    }

    // Keep a link to the exact note heading, including for arbitrary picked documents.
    // It survives retries, delayed uploads and renaming the topic. Keep file extensions.
    static String tripName(String stamp, String name) {
        String prefix = "dtt-" + stamp.replace("-", "").replace(" ", "-").replace(":", "") + "--";
        int start = Math.max(0, name.length() + prefix.length() - 255);
        if (start > 0 && Character.isLowSurrogate(name.charAt(start))) start++;
        return prefix + name.substring(start).replace('/', '_').replace('\\', '_');
    }
}
