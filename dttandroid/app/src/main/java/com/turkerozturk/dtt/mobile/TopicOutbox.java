package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import static com.turkerozturk.dtt.mobile.Json.*;

/** Independent of daily entries. A receipt is the only automatic reason to remove an upload. */
final class TopicOutbox {
    private final Journal j;
    private final String prefix;
    private final Vault vault;

    TopicOutbox(Journal journal) {
        j = journal;
        prefix = "topic-out/" + j.profile + "/";
        vault = j.vault;
    }

    private String blob(String operation) { return "topic-data/" + j.profile + "/" + operation; }

    String add(String id, String name, byte[] bytes) {
        String op = UUID.randomUUID().toString();
        if (name.trim().isEmpty() || name.length() > 255 || bytes.length == 0 || bytes.length > 8*1024*1024)
            throw new IllegalArgumentException();
        vault.atomic(() -> {
            if (!j.profile.equals(Journal.active(vault))) throw Issue.EDIT_CHANGED.state();
            String target = j.canonical(id);
            vault.write(blob(op), bytes);
            vault.put(prefix + op, obj("operation", op, "filename", name, "topic", target, "size", bytes.length));
        });
        return op;
    }

    List<JSONObject> list() {
        synchronized (vault) {
            var rows = new ArrayList<JSONObject>();
            for (String key : vault.keys(prefix)) {
                JSONObject row = vault.get(key);
                set(row, "topic", j.canonical(row.optString("topic")));
                rows.add(row);
            }
            return rows;
        }
    }

    boolean has(String id) {
        for (JSONObject row : list()) if (id.equals(row.optString("topic"))) return true;
        return false;
    }

    boolean retryPending() {
        for (JSONObject row : list()) if (!row.has("error")) return true;
        return false;
    }

    byte[] bytes(String op) { return vault.read(blob(op)); }

    // Serialised with uploads on Sync.worker, including user-requested cancellations.
    boolean remove(String op) {
        boolean[] removed = {false};
        vault.atomic(() -> {
            if (!vault.get(prefix + op).has("operation")) return;
            vault.put(prefix + op, null);
            vault.write(blob(op), null);
            removed[0] = true;
        });
        return removed[0];
    }

    void problem(String op, JSONObject error) {
        vault.atomic(() -> {
            JSONObject row = vault.get(prefix + op);
            if (row.has("operation")) {
                set(row, "error", error);
                vault.put(prefix + op, row);
            }
        });
    }

    interface Sender { long upload(JSONObject meta, byte[] bytes) throws IOException; }

    boolean send(JSONObject row, Sender sender) throws IOException {
        String id = row.optString("topic"), op = row.optString("operation");
        if (id.startsWith("-")) return false;
        if (Long.parseLong(id) < 1 || !j.canonical(vault.get(prefix + op).optString("topic")).equals(id))
            throw Issue.EDIT_CHANGED.state();
        byte[] data = bytes(op);
        if (data == null) throw new MobileApi.Failure(0, Issue.FILE_MISSING);
        JSONObject meta = obj("operation", op, "id", Long.parseLong(id), "filename", row.optString("filename"));
        if (sender.upload(meta, data) <= 0) throw new MobileApi.Failure(0, Issue.UNEXPECTED_API);
        return remove(op);
    }
}
