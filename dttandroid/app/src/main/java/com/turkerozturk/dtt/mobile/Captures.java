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

    boolean any() { return !j.vault.keys(prefix).isEmpty(); }

    List<JSONObject> list() {
        List<JSONObject> result = new ArrayList<>();
        for (String key : j.vault.keys(prefix)) result.add(j.vault.get(key));
        result.sort((a,b) -> Long.compare(b.optLong("at"), a.optLong("at")));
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
            j.vault.put(prefix + id, file == null ? null : c);
        });
    }

    static String join(String before, String after) {
        return before + (before.isEmpty() || before.endsWith("\n") || after.isEmpty() ? "" : "\n") + after;
    }

    void assign(String id, String topic) {
        j.vault.atomic(() -> {
            JSONObject c = get(id);
            String stamp = c.optString("stamp");
            String note = join(join(stamp, c.optString("gps")), c.optString("text"));
            j.enqueueCapture(stamp.substring(0,10), topic, note, c.optJSONObject("files"));
            j.vault.put(prefix + id, null);
        });
    }
}
