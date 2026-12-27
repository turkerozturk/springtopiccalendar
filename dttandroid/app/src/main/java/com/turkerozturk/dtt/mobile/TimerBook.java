package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static com.turkerozturk.dtt.mobile.Json.*;

/** One small profile-local journal. The elapsed time is derived, never ticked into storage. */
final class TimerBook {
    static final AtomicLong generation = new AtomicLong();
    private final Journal journal;
    private final Vault vault;
    private final String key;

    TimerBook(Journal journal) {
        this.journal = journal;
        vault = journal.vault;
        key = "watches/" + journal.profile;
    }

    JSONObject runs() {
        JSONObject rows = vault.get(key).optJSONObject("runs");
        return rows == null ? obj() : rows;
    }

    boolean automatic() {
        JSONObject book = vault.get(key);
        return book.has("auto") ? book.optBoolean("auto")
                : PhoneClock.sharing(journal) || journal.config().optBoolean("auto");
    }

    void automatic(boolean enabled) {
        vault.atomic(() -> {
            JSONObject book = vault.get(key);
            set(book, "auto", enabled);
            save(book);
        });
    }

    private void save(JSONObject book) {
        vault.put(key, book);
        generation.incrementAndGet();
    }

    static long seconds(JSONObject run, long now) {
        return Math.max(0, run.optLong("stoppedAt", now) - run.optLong("startedAt")) / 1000;
    }

    static boolean pending(JSONObject run) { return run.optBoolean("create") || run.has("stoppedAt"); }

    int waiting() {
        int count = 0;
        JSONObject rows = runs();
        for (String id : Journal.keys(rows)) if (pending(rows.optJSONObject(id))) count++;
        return count;
    }

    // Object key order is unspecified. Finish an earlier run before uploading a
    // subsequent offline restart for the same topic, even after an app restart.
    static List<String> chronological(JSONObject rows) {
        List<String> ids = Journal.keys(rows);
        ids.sort((a, b) -> {
            JSONObject left = rows.optJSONObject(a), right = rows.optJSONObject(b);
            int order = Long.compare(left.optLong("startedAt"), right.optLong("startedAt"));
            return order != 0 ? order : Boolean.compare(right.has("stoppedAt"), left.has("stoppedAt"));
        });
        return ids;
    }

    static JSONObject active(JSONObject rows, String topic) {
        for (String id : Journal.keys(rows)) {
            JSONObject row = rows.optJSONObject(id);
            if (topic.equals(row.optString("topicId")) && !row.has("stoppedAt") && !row.has("rejected")) return row;
        }
        return null;
    }

    // Recording with idle paused needs a live server because the server owns the idle transition.
    JSONObject start(String topic, String name, boolean keepIdle, boolean parallel, long now) {
        String id = UUID.randomUUID().toString();
        if (Long.parseLong(topic) < 1 || (parallel && !keepIdle)) throw Issue.MISSING_TOPIC.invalid();
        JSONObject run = obj("runId", id, "topicId", Long.parseLong(topic), "topicName", name,
                "startedAt", now, "keepIdle", keepIdle, "parallel", parallel, "create", true);
        vault.atomic(() -> {
            JSONObject book = vault.get(key), rows = book.optJSONObject("runs");
            if (rows == null) rows = obj();
            if (!journal.profile.equals(Journal.active(vault)) || active(rows, topic) != null)
                throw Issue.TIMER_RUNNING.state();
            set(run, "cutoff", book.optString("cutoff"));
            if (keepIdle) {
                set(rows, id, run);
                set(book, "runs", rows);
                save(book);
            }
        });
        return run;
    }

    JSONObject stop(String id, long now) {
        JSONObject[] result = new JSONObject[1];
        vault.atomic(() -> {
            JSONObject book = vault.get(key), rows = book.optJSONObject("runs");
            JSONObject run = rows == null ? null : rows.optJSONObject(id);
            if (!journal.profile.equals(Journal.active(vault)) || run == null || run.has("stoppedAt")
                    || now < run.optLong("startedAt")) throw Issue.CLOCK_CHANGED.state();
            set(run, "stoppedAt", now);
            result[0] = run;
            if (run.optBoolean("keepIdle")) save(book);
        });
        return result[0];
    }

    private static boolean sameChange(JSONObject row, JSONObject sent) {
        return row != null && sent != null && row.optString("runId").equals(sent.optString("runId"))
                && row.optLong("stoppedAt") == sent.optLong("stoppedAt");
    }

    void discard(JSONObject rejected) {
        vault.atomic(() -> {
            JSONObject book = vault.get(key), rows = book.optJSONObject("runs");
            String id = rejected.optString("runId");
            JSONObject row = rows == null ? null : rows.optJSONObject(id);
            if (!sameChange(row, rejected) || !row.has("rejected")) throw Issue.EDIT_CHANGED.state();
            rows.remove(id);
            save(book);
        });
    }

    private void rejected(JSONObject sent, int status) {
        vault.atomic(() -> {
            JSONObject book = vault.get(key), rows = book.optJSONObject("runs");
            JSONObject row = rows == null ? null : rows.optJSONObject(sent.optString("runId"));
            if (!sameChange(row, sent) || row.optInt("rejected") == status) return;
            set(row, "rejected", status);
            save(book);
        });
    }

    private JSONObject command(JSONObject row) {
        JSONObject change = obj("zone", journal.zone().getId(), "now", System.currentTimeMillis());
        for (String field : new String[]{"runId","topicId","startedAt","stoppedAt","create","keepIdle","parallel","cutoff"})
            if (row.has(field)) set(change, field, row.opt(field));
        return change;
    }

    // All network operations use Sync.worker. A stop can still occur on the UI thread
    // during a start request. Preserve that stop until the server has acknowledged it.
    void accept(JSONObject reply, JSONObject sent, long now) {
        JSONArray incoming = reply.optJSONArray("running");
        if (!journal.zone().getId().equals(reply.optString("zone"))) throw Issue.ZONE_CHANGED.state();
        if (!PhoneClock.recent(reply, now)) throw Issue.CLOCK_CHANGED.state();
        if (incoming == null) throw Issue.INCOMPLETE.state();
        JSONObject rows = obj();
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject row = incoming.optJSONObject(i);
            if (row == null || row.optLong("startedAt") <= 0 || row.optLong("topicId") <= 0
                    || !row.has("keepIdle") || !row.has("parallel") || !row.has("runId"))
                throw Issue.INCOMPLETE.state();
            String id = UUID.fromString(row.optString("runId")).toString();
            if (rows.has(id)) throw Issue.INCOMPLETE.state();
            set(rows, id, row);
        }
        vault.atomic(() -> {
            JSONObject book = vault.get(key);
            String before = book.toString();
            JSONObject previous = book.optJSONObject("runs");
            if (previous == null) previous = obj();
            for (String id : Journal.keys(previous)) {
                JSONObject old = previous.optJSONObject(id);
                if (pending(old) && !sameChange(old, sent)) set(rows, id, old);
            }
            if (!previous.toString().equals(rows.toString()) || sent != null) set(book, "refreshDay", true);
            set(book, "runs", rows);
            set(book, "cutoff", reply.optString("cutoff"));
            if (!before.equals(book.toString())) save(book);
        });
    }

    void dayRead() {
        vault.atomic(() -> {
            JSONObject book = vault.get(key);
            if (book.remove("refreshDay") != null) vault.put(key, book);
        });
    }

    // The timer-only exchange never uploads an entry, note, attachment or health value.
    boolean exchange(MobileApi api, JSONObject live, boolean retry, boolean loadDay) throws IOException {
        boolean elsewhere = false;
        if (live != null) {
            JSONObject state = api.timers(command(live));
            accept(state, live, System.currentTimeMillis());
            elsewhere = state.optBoolean("alreadyStopped");
        } else {
            accept(api.timers(null), null, System.currentTimeMillis());
        }
        // A live start/stop may be used even with manual uploads. Leave unrelated local runs alone.
        JSONObject rows = live == null ? runs() : obj();
        for (String id : chronological(rows)) {
            JSONObject sent = rows.optJSONObject(id);
            if (!pending(sent) || (sent.has("rejected") && !retry)) continue;
            try {
                JSONObject reply = api.timers(command(sent));
                accept(reply, sent, System.currentTimeMillis());
                elsewhere |= reply.optBoolean("alreadyStopped");
            } catch (MobileApi.Failure failure) {
                if (failure.status != 400 && failure.status != 404 && failure.status != 409) throw failure;
                rejected(sent, failure.status);
            }
        }
        if (loadDay && vault.get(key).optBoolean("refreshDay")) {
            String date = journal.today();
            journal.acceptDay(date, api.day(date));
            dayRead();
            Sync.generation++;
        }
        return elsewhere;
    }
}
