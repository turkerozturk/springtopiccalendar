package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.turkerozturk.dtt.mobile.Json.*;

/** A local view consists of the last acknowledged snapshot followed by immutable edits.
 * Only an acknowledgement can remove a sent operation. The network never holds the vault lock. */
final class Journal {
    final Vault vault;
    final String profile;
    private final String prefix;

    Journal(Vault vault, String profile) {
        this.vault = vault;
        this.profile = profile;
        prefix = "day/" + profile + "/";
    }

    static String active(Vault vault) { return vault.get("active").optString("profile"); }
    JSONObject config() { return vault.get("server/" + profile); }
    JSONObject catalog() { return vault.get("catalog/" + profile); }
    JSONObject clock() { return vault.get("clock/" + profile); }
    ZoneId zone() { return ZoneId.of(config().optString("zone", ZoneId.systemDefault().getId())); }
    String today() { return LocalDate.now(zone()).toString(); }
    JSONObject day(String date) { return vault.get(prefix + date); }

    static List<String> keys(JSONObject data) {
        List<String> result = new ArrayList<>();
        for (Iterator<String> it = data.keys(); it.hasNext();) result.add(it.next());
        return result;
    }

    static JSONObject base(JSONObject slot) {
        return slot == null ? obj() : slot.optJSONObject("base");
    }

    static int count(JSONObject slot) { return slot == null ? 0 : slot.optJSONArray("queue").length(); }

    static JSONObject view(JSONObject slot) {
        if (slot == null) return null;
        JSONObject value = parse(base(slot).toString());
        boolean exists = value.optLong("id") > 0;
        for (int n = 0; n < count(slot); n++) {
            JSONObject edit = slot.optJSONArray("queue").optJSONObject(n);
            String kind = edit.optString("kind");
            if ("DELETE".equals(kind)) {
                value = obj();
                exists = false;
                continue;
            }
            exists = true;
            if ("ADD".equals(kind)) {
                set(value, "seconds", Math.addExact(value.optLong("seconds"), edit.optLong("seconds")));
                set(value, "count", value.optLong("count") + 1);
            } else if ("FILE".equals(kind)) {
                set(value, "attachments", value.optInt("attachments") + 1);
            } else {
                for (String field : new String[]{"note", "status", "seconds"}) {
                    if (edit.has(field)) set(value, field, edit.opt(field));
                }
            }
        }
        return exists ? value : null;
    }

    static String version(JSONObject slot) {
        if (slot == null) return "new";
        return count(slot) == 0 ? base(slot).optString("revision", "new")
                : slot.optJSONArray("queue").optJSONObject(count(slot) - 1).optString("operation");
    }

    private static JSONObject slot(JSONObject snapshot) { return obj("base", snapshot, "queue", new JSONArray()); }
    private static JSONObject append(JSONObject day, String topic, JSONObject edit) {
        JSONObject row = day.optJSONObject(topic);
        if (row == null) {
            row = slot(obj("topicId", Long.parseLong(topic), "revision", "new", "id", 0));
            set(day, topic, row);
        }
        set(edit, "operation", UUID.randomUUID().toString());
        row.optJSONArray("queue").put(edit);
        return row;
    }

    void edit(String date, String topic, String expected, JSONObject edit) {
        vault.atomic(() -> {
            JSONObject day = day(date);
            JSONObject row = day.optJSONObject(topic);
            if (!version(row).equals(expected)) throw new IllegalStateException("Kayıt değişti. Düzenlemeyi yeniden aç.");
            if (edit.optString("kind").equals("DELETE") && row != null &&
                    base(row).optLong("id") == 0 && !row.optBoolean("sent")) {
                discardFiles(row);
                day.remove(topic);
            } else {
                append(day, topic, edit);
            }
            vault.put(prefix + date, day);
        });
    }

    void attach(String date, String topic, String filename, byte[] bytes) {
        vault.atomic(() -> {
            JSONObject day = day(date);
            if (view(day.optJSONObject(topic)) == null) throw new IllegalStateException("Önce kaydı oluştur.");
            JSONObject file = obj("kind", "FILE", "filename", filename);
            append(day, topic, file);
            vault.write("file/" + file.optString("operation"), bytes);
            vault.put(prefix + date, day);
        });
    }

    static long idleStart(long since, long now, ZoneId zone) {
        long midnight = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().atStartOfDay(zone).toInstant().toEpochMilli();
        return Math.max(midnight, since <= 0 || since > now ? now : since);
    }

    static long share(long total, int parts, int index) {
        return total / parts + (index < total % parts ? 1 : 0);
    }

    void credit(long capturedSince, long through, LinkedHashMap<String, Long> seconds) {
        vault.atomic(() -> {
            ZoneId zone = zone();
            long cursor = idleStart(clock().optLong("since"), through, zone);
            if (cursor != capturedSince || seconds.isEmpty()) throw new IllegalStateException("Sayaç değişti. Yeniden aç.");
            String date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate().toString();
            JSONObject day = day(date);
            for (Map.Entry<String, Long> part : seconds.entrySet()) {
                long amount = part.getValue();
                if (amount < 1 || amount > (through - cursor) / 1000) {
                    throw new IllegalArgumentException("Payların toplamı boşta geçen süreyi aşamaz.");
                }
                append(day, part.getKey(), obj("kind", "ADD", "seconds", amount, "start", cursor));
                cursor += amount * 1000;
            }
            vault.put(prefix + date, day);
            vault.put("clock/" + profile, obj("since", cursor));
        });
    }

    void acceptDay(String date, JSONArray rows) {
        vault.atomic(() -> {
            JSONObject old = day(date), fresh = obj();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject item = rows.optJSONObject(i);
                String id = item.optString("topicId");
                if (fresh.has(id) || id.isEmpty() || !item.has("revision")) {
                    throw new IllegalArgumentException("Belirsiz sunucu kaydı. Gün yenilenmedi.");
                }
                set(fresh, id, slot(item));
            }
            for (String id : keys(old)) if (count(old.optJSONObject(id)) > 0) set(fresh, id, old.optJSONObject(id));
            vault.put(prefix + date, fresh);
            // Only today's clean snapshot needs to be available locally. Never expire unacknowledged days.
            for (String key : vault.keys(prefix)) {
                if (key.equals(prefix + date)) continue;
                JSONObject past = vault.get(key);
                for (String id : keys(past)) if (count(past.optJSONObject(id)) == 0) past.remove(id);
                if (past.length() == 0) vault.put(key, null);
                else vault.put(key, past);
            }
        });
    }

    static final class Pending {
        final String date, topic;
        final JSONObject slot;
        Pending(String date, String topic, JSONObject slot) { this.date = date; this.topic = topic; this.slot = slot; }
    }

    List<Pending> pending() {
        List<Pending> result = new ArrayList<>();
        for (String key : vault.keys(prefix)) {
            JSONObject day = vault.get(key);
            for (String topic : keys(day)) {
                JSONObject row = day.optJSONObject(topic);
                if (count(row) > 0) result.add(new Pending(key.substring(prefix.length()), topic, row));
            }
        }
        return result;
    }

    JSONObject prepare(String date, String topic) {
        JSONObject request = obj();
        vault.atomic(() -> {
            JSONObject day = day(date), row = day.optJSONObject(topic);
            if (count(row) == 0 || row.has("conflict")) return;
            JSONObject first = row.optJSONArray("queue").optJSONObject(0);
            for (String key : keys(first)) set(request, key, first.opt(key));
            set(request, "revision", base(row).optString("revision"));
            set(request, "topicId", Long.parseLong(topic));
            set(request, "date", date);
            if (!row.optBoolean("sent")) {
                row.remove("rejected");
                set(row, "sent", true);
                vault.put(prefix + date, day);
            }
        });
        return request;
    }

    void acknowledge(JSONObject request, JSONObject reply) {
        vault.atomic(() -> {
            String date = request.optString("date"), topic = request.optString("topicId");
            JSONObject day = day(date), row = day.optJSONObject(topic);
            JSONObject remote = reply.optJSONObject("current");
            if (remote == null || !topic.equals(remote.optString("topicId")) || !remote.has("revision")
                    || !reply.has("revision") || !reply.has("applied")) throw new IllegalStateException("Eksik sunucu yanıtı.");
            if (count(row) == 0) return;
            JSONArray queue = row.optJSONArray("queue");
            if (!queue.optJSONObject(0).optString("operation").equals(request.optString("operation"))) return;
            row.remove("sent");
            if (reply.optBoolean("applied")) {
                removeFirst(queue);
                // Even a successful replay may be followed by a newer edit in a browser.
                if (queue.length() > 0 && !reply.optString("revision").equals(remote.optString("revision"))) {
                    set(row, "conflict", remote);
                } else {
                    set(row, "base", remote);
                }
                if (queue.length() == 0 && remote.optLong("id") == 0) day.remove(topic);
            } else if (additionsOnly(queue) && remote.optLong("id") != 0 &&
                    (base(row).optLong("id") == 0 || base(row).optLong("id") == remote.optLong("id"))) {
                // Retry additive time against the latest totals. Notes and status stay on the server.
                set(row, "base", remote);
            } else {
                set(row, "conflict", remote);
            }
            vault.put(prefix + date, day);
        });
    }

    private static boolean additionsOnly(JSONArray queue) {
        for (int i = 0; i < queue.length(); i++) if (!"ADD".equals(queue.optJSONObject(i).optString("kind"))) return false;
        return true;
    }

    private void removeFirst(JSONArray queue) {
        JSONObject removed = (JSONObject) queue.remove(0);
        if ("FILE".equals(removed.optString("kind"))) vault.write("file/" + removed.optString("operation"), null);
    }

    private void discardFiles(JSONObject row) {
        JSONArray queue = row.optJSONArray("queue");
        while (queue.length() != 0) removeFirst(queue);
    }

    // A missing topic or a rejected file should not leave an unremovable queue.
    // An ambiguous network failure is never treated as a refusal.
    void rejected(JSONObject request, String reason) {
        vault.atomic(() -> {
            String date = request.optString("date");
            JSONObject day = day(date), row = day.optJSONObject(request.optString("topicId"));
            if (count(row) == 0 || !row.optJSONArray("queue").optJSONObject(0)
                    .optString("operation").equals(request.optString("operation"))) return;
            row.remove("sent");
            set(row, "rejected", reason);
            vault.put(prefix + date, day);
        });
    }

    void cancelRejected(Pending item) {
        vault.atomic(() -> {
            JSONObject day = day(item.date), row = day.optJSONObject(item.topic);
            if (row == null || !row.has("rejected") || row.optBoolean("sent") || !version(row).equals(version(item.slot))) {
                throw new IllegalStateException("Kayıt değişti. Tekrar kontrol et.");
            }
            discardFiles(row);
            row.remove("rejected");
            if (base(row).optLong("id") == 0) day.remove(item.topic);
            vault.put(prefix + item.date, day);
        });
    }

    void resolve(Pending item, boolean useLocal) {
        vault.atomic(() -> {
            JSONObject day = day(item.date), row = day.optJSONObject(item.topic);
            if (row == null || !row.has("conflict") || !version(row).equals(version(item.slot))) {
                throw new IllegalStateException("Kayıt değişti. Tekrar kontrol et.");
            }
            JSONObject remote = (JSONObject) row.remove("conflict");
            if (!useLocal) discardFiles(row);
            else if (remote.optLong("id") == 0 && "FILE".equals(row.optJSONArray("queue").optJSONObject(0).optString("kind"))) {
                throw new IllegalStateException("Ek için sunucu kaydı gerekiyor. Önce web üzerinden kaydı geri getir.");
            }
            set(row, "base", remote);
            if (count(row) == 0 && remote.optLong("id") == 0) day.remove(item.topic);
            vault.put(prefix + item.date, day);
        });
    }
}
