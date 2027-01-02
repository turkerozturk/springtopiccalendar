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
    JSONObject catalog() {
        synchronized (vault) {
            JSONObject data = new CatalogCache(vault, profile).read();
            set(data, "drafts", drafts());
            return data;
        }
    }

    JSONObject filters() { return vault.get("picker/" + profile); }
    void filters(boolean titles, boolean prefix, String category, boolean food) {
        vault.put("picker/" + profile, obj("titles", titles, "prefix", prefix, "category", category, "food", food));
    }

    TopicOutbox photos() { return new TopicOutbox(this); }
    int pendingCount() {
        int count = pending().size() + photos().list().size();
        JSONObject drafts = drafts();
        for (String id : keys(drafts)) if (drafts.optJSONObject(id).optBoolean("publish")) count++;
        return count;
    }

    JSONObject drafts() { return vault.get("drafts/" + profile); }

    String draft(String title) {
        String name = title.trim();
        if (name.isEmpty() || name.length() > 255 || name.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException();
        String[] result = new String[1];
        vault.atomic(() -> {
            JSONObject drafts = drafts();
            for (String id : keys(drafts)) {
                if (name.equalsIgnoreCase(drafts.optJSONObject(id).optString("name"))) {
                    result[0] = id;
                    return;
                }
            }
            String id = Long.toString(-1 - (UUID.randomUUID().getMostSignificantBits() & 0x1ffffffffffffL));
            if (drafts.has(id)) throw Issue.EDIT_CHANGED.state();
            set(drafts, id, obj("name", name, "operation", UUID.randomUUID().toString()));
            vault.put("drafts/" + profile, drafts);
            result[0] = id;
        });
        return result[0];
    }

    void changeDraft(String id, String operation, JSONObject fields, boolean rich) {
        vault.atomic(() -> {
            JSONObject all = drafts(), old = all.optJSONObject(id);
            if (old == null || !operation.equals(old.optString("operation")) || old.optBoolean("sending"))
                throw Issue.EDIT_CHANGED.state();
            String name = fields.optString("name").trim();
            if (name.isEmpty() || name.length() > 255 || name.chars().anyMatch(Character::isISOControl))
                throw new IllegalArgumentException();
            for (String other : keys(all)) if (!other.equals(id) &&
                    name.equalsIgnoreCase(all.optJSONObject(other).optString("name"))) throw Issue.EDIT_CHANGED.state();
            JSONObject draft = obj("name", name, "operation", UUID.randomUUID().toString());
            if (rich) set(draft, "fields", fields);
            if (old.optBoolean("publish")) set(draft, "publish", true);
            set(all, id, draft);
            vault.put("drafts/" + profile, all);
        });
    }

    // Freeze the exact payload before I/O. A lost acknowledgement must retry the same UUID.
    JSONObject sending(String id, boolean sending) {
        JSONObject copy = obj();
        vault.atomic(() -> {
            JSONObject all = drafts(), draft = all.optJSONObject(id);
            if (draft == null) throw Issue.EDIT_CHANGED.state();
            set(draft, "sending", sending);
            vault.put("drafts/" + profile, all);
            set(copy, "operation", draft.optString("operation"));
            String key = draft.has("fields") ? "fields" : "name";
            set(copy, key, draft.opt(key));
        });
        return copy;
    }

    // A picker or document provider may stay open while a job resolves the provisional ID.
    String canonical(String topic) {
        if (!topic.startsWith("-")) return topic;
        String real = vault.get("aliases/" + profile).optString(topic);
        if (!real.isEmpty()) return real;
        if (!drafts().has(topic)) throw Issue.EDIT_CHANGED.state();
        return topic;
    }

    void resolveDraft(String local, long serverId) {
        if (serverId < 1 || !local.startsWith("-")) throw Issue.INCOMPLETE.state();
        String real = Long.toString(serverId);
        vault.atomic(() -> {
            JSONObject drafts = drafts();
            if (!drafts.has(local)) return;
            // Keep both queues intact if a second edit is already waiting under the real ID.
            // The real row will be sent first and the draft can retry on the next pass.
            for (String key : vault.keys(prefix)) {
                JSONObject day = vault.get(key);
                if (day.has(local) && count(day.optJSONObject(real)) > 0) throw Issue.EDIT_CHANGED.state();
            }
            for (String key : vault.keys(prefix)) {
                JSONObject day = vault.get(key);
                JSONObject row = (JSONObject) day.remove(local);
                if (row == null) continue;
                row.remove("rejected");
                set(base(row), "topicId", serverId);
                set(day, real, row);
                vault.put(key, day);
            }
            JSONObject aliases = vault.get("aliases/" + profile);
            set(aliases, local, real);
            vault.put("aliases/" + profile, aliases);
            drafts.remove(local);
            vault.put("drafts/" + profile, drafts);
        });
    }
    JSONObject clock() { return vault.get("clock/" + profile); }
    ZoneId zone() { return ZoneId.of(config().optString("zone", ZoneId.systemDefault().getId())); }
    String today() { return LocalDate.now(zone()).toString(); }
    JSONObject day(String date) { return vault.get(prefix + date); }

    // The journal already prunes clean past days. Browsing never fetches or retains them.
    List<String> reportDays() {
        String today = today();
        var dates = new java.util.TreeSet<String>();
        dates.add(today);
        for (String key : vault.keys(prefix)) {
            String date = key.substring(prefix.length());
            if (date.compareTo(today) < 0) dates.add(date);
        }
        return new ArrayList<>(dates);
    }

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
            if ("APPEND".equals(kind)) {
                if (!exists) set(value, "status", 1);
                set(value, "note", Captures.join(value.optString("note"), edit.optString("note")));
                exists = true;
                continue;
            }
            if ("VISIT".equals(kind)) {
                String previous = value.optString("note");
                set(value, "status", 1);
                set(value, "note", edit.optString("note") + (previous.isEmpty() ? "" : "\n" + previous));
                exists = true;
                continue;
            }
            if ("FOOD".equals(kind)) {
                if (!exists) set(value, "status", 1);
                set(value, "note", Food.append(value.optString("note"), edit.optString("note")));
                exists = true;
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
        // Freeze the time in the encrypted queue, never invent one on retry or after an upgrade.
        if (!edit.has("deviceCreatedAt") && !"FILE".equals(edit.optString("kind")))
            set(edit, "deviceCreatedAt", System.currentTimeMillis());
        row.optJSONArray("queue").put(edit);
        return row;
    }

    void edit(String date, String selected, String expected, JSONObject edit) {
        vault.atomic(() -> {
            String topic = canonical(selected);
            JSONObject day = day(date);
            JSONObject row = day.optJSONObject(topic);
            if (!version(row).equals(expected)) throw Issue.EDIT_CHANGED.state();
            if (edit.optString("kind").equals("DELETE") && row != null &&
                    base(row).optLong("id") == 0 && !row.optBoolean("sent")) {
                discardQueue(row);
                day.remove(topic);
            } else {
                append(day, topic, edit);
            }
            vault.put(prefix + date, day);
        });
    }

    String foodPlan() { return vault.get("food-plan/" + profile).optString("text"); }

    void savePlan(String text) {
        vault.put("food-plan/" + profile, text.isEmpty() ? null : obj("text", text));
    }

    // Validate the entire batch before saving. Move the plan and pending operations together.
    void recordFood(String date, FoodPlan plan, int line) {
        vault.atomic(() -> {
            if (!profile.equals(active(vault)) || !today().equals(date) || !foodPlan().equals(plan.raw))
                throw Issue.FOOD_CHANGED.state();
            Map<String, String> portions = plan.portions(line);
            var latest = new FoodPlan(plan.raw, new FoodPlan.Index(new Catalog(catalog())));
            if (!latest.portions(line).equals(portions)) throw Issue.FOOD_CHANGED.state();
            addPortions(date, portions);
            savePlan(plan.remaining(line));
        });
    }

    // Never retarget an edit that may already have an operation receipt.
    // Return true when moved locally, false if the server owns the entry.
    boolean moveFood(String date, String source, String target, String revision, JSONObject result) {
        boolean[] local = {false};
        vault.atomic(() -> {
            JSONObject day = day(date), row = day.optJSONObject(source);
            if (!profile.equals(active(vault)) || !today().equals(date) || row == null || source.equals(target)
                    || !version(row).equals(revision)) throw Issue.FOOD_CHANGED.state();
            if (day.has(target)) throw Issue.FOOD_TAKEN.state();
            var foods = new Catalog(catalog()).foods;
            if (!foods.containsKey(source) || !foods.containsKey(target)) throw Issue.FOOD_CHANGED.state();
            if (count(row) > 0) {
                if (result != null || base(row).optLong("id") != 0 || row.optBoolean("sent")
                        || row.has("conflict") || row.has("rejected")) throw Issue.FOOD_SYNC.state();
                for (int n = 0; n < count(row); n++) {
                    var edit = row.optJSONArray("queue").optJSONObject(n);
                    if (!"FOOD".equals(edit.optString("kind"))) throw Issue.FOOD_SYNC.state();
                    append(day, target, obj("kind", "FOOD", "note", edit.optString("note"),
                            "deviceCreatedAt", edit.optLong("deviceCreatedAt")));
                }
                local[0] = true;
            } else {
                if (target.startsWith("-") || source.startsWith("-")) throw Issue.FOOD_SYNC.state();
                if (result == null) return;
                if (!result.optString("topicId").equals(target) || result.optLong("id") != base(row).optLong("id")
                        || result.optString("revision").isEmpty()) throw Issue.INCOMPLETE.state();
                set(day, target, slot(result));
            }
            day.remove(source);
            vault.put(prefix + date, day);
        });
        return local[0];
    }

    String quickList() { return vault.get("quick-food/" + profile).optString("text"); }

    void saveQuick(String text) {
        vault.put("quick-food/" + profile, text.isEmpty() ? null : obj("text", text));
    }

    void recordQuick(String date, QuickFood list) {
        vault.atomic(() -> {
            if (!list.valid || !profile.equals(active(vault)) || !today().equals(date) || !quickList().equals(list.raw))
                throw Issue.FOOD_CHANGED.state();
            var latest = new QuickFood(list.raw, new Catalog(catalog()));
            if (!latest.valid || !list.resolved.equals(latest.resolved) || !list.portions.equals(latest.portions))
                throw Issue.FOOD_CHANGED.state();
            JSONObject all = drafts();
            for (var item : latest.create.entrySet()) {
                String id = newFoodDraft(all,item.getValue());
                String amount = latest.portions.remove(item.getKey());
                if (amount != null) latest.portions.put(id, amount);
            }
            if (!latest.create.isEmpty()) vault.put("drafts/" + profile, all);
            addPortions(date, latest.portions);
            saveQuick("");
        });
    }

    private String newFoodDraft(JSONObject all, String name) {
        String id = Long.toString(-1 - (UUID.randomUUID().getMostSignificantBits() & 0x1ffffffffffffL));
        if (all.has(id)) throw Issue.EDIT_CHANGED.state();
        set(all,id,obj("name",name,"operation",UUID.randomUUID().toString(),"publish",true,
                "fields",obj("name",name,"description","#food","tags","")));
        return id;
    }

    // Name and grams are separate so a package name ending in "80 g" stays intact.
    void createFood(String date, String title, String raw) {
        String name = title.trim();
        if (name.isEmpty() || name.length()>255 || name.startsWith("#") || name.chars().anyMatch(Character::isISOControl))
            throw Issue.FOOD_NAME.invalid();
        var serving = Food.input(raw);
        if (!raw.trim().isEmpty() && serving == null) throw Issue.FOOD_AMOUNT.invalid();
        vault.atomic(() -> {
            if (!profile.equals(active(vault)) || !today().equals(date)) throw Issue.FOOD_CHANGED.state();
            var latest = new Catalog(catalog());
            if (latest.unavailable || !latest.foodCatalog) throw Issue.FOOD_CHANGED.state();
            String folded = Catalog.fold(name);
            for (var t : latest.topics.values()) {
                if (t.titleKey.trim().equals(folded)) throw Issue.DUPLICATE_NAME.invalid();
            }
            var all = drafts();
            String id = newFoodDraft(all,name);
            vault.put("drafts/"+profile,all);
            if (serving != null) addPortions(date,java.util.Collections.singletonMap(id,serving.expression));
        });
    }

    private void addPortions(String date, Map<String,String> portions) {
        JSONObject day = day(date);
        for (var part : portions.entrySet()) {
            String id = part.getKey();
            JSONObject row = day.optJSONObject(id);
            if (row != null && (row.has("conflict") || row.has("rejected"))) throw Issue.CONFLICT.state();
            JSONObject old = view(row);
            Food.check(old == null ? "" : old.optString("note"), part.getValue());
            append(day, id, obj("kind", "FOOD", "note", part.getValue()));
        }
        vault.put(prefix + date, day);
    }

    // Called by Measurements.queue inside the vault transaction.
    void updateMeasurement(String date, String topic, String unit, String note) {
        JSONObject day = day(date), row = day.optJSONObject(topic);
        JSONArray queue = row.optJSONArray("queue");
        JSONObject edit = obj("kind", "SET", "measurement", unit, "note", note);
        if (queue.length() > (row.optBoolean("sent") ? 1 : 0)) {
            JSONObject previous = (JSONObject) queue.remove(queue.length() - 1);
            set(edit, "deviceCreatedAt", previous.optLong("deviceCreatedAt"));
        }
        if (queue.length() == 0 && base(row).optLong("id") == 0) set(edit, "status", 1);
        append(day, topic, edit);
        vault.put(prefix + date, day);
    }

    // Capture files already have immutable operation IDs in the encrypted vault.
    // Transfer their ownership without copying or decrypting large photos.
    void enqueueCapture(String date, String selected, String note, JSONObject files, long capturedAt) {
        vault.atomic(() -> {
            String topic = canonical(selected);
            JSONObject day = day(date), row = day.optJSONObject(topic);
            if (row != null && (row.has("conflict") || row.has("rejected"))) throw Issue.CONFLICT.state();
            JSONObject current = view(row);
            if (Captures.join(current == null ? "" : current.optString("note"), note).length() > 65536)
                throw Issue.FOOD_LENGTH.invalid();
            row = append(day, topic, obj("kind", "APPEND", "note", note, "deviceCreatedAt", capturedAt));
            for (String id : keys(files)) {
                row.optJSONArray("queue").put(obj("kind", "FILE", "operation", id, "captureFile", true,
                        "filename", files.optJSONObject(id).optString("name")));
            }
            vault.put(prefix + date, day);
        });
    }

    void attach(String date, String selected, String filename, byte[] bytes) {
        vault.atomic(() -> {
            String topic = canonical(selected);
            JSONObject day = day(date);
            if (view(day.optJSONObject(topic)) == null) throw Issue.CREATE_FIRST.state();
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

    // A clock explicitly taken over from the web keeps its exact start past midnight.
    // Ordinary local clocks retain their existing today-only behaviour.
    static long idleStart(JSONObject clock, long now, ZoneId zone) {
        long since = clock.optLong("since");
        if (clock.optBoolean("transferred") && since > 0 && since <= now) return since;
        return idleStart(since, now, zone);
    }

    static long share(long total, int parts, int index) {
        return total / parts + (index < total % parts ? 1 : 0);
    }

    void credit(long capturedSince, long through, LinkedHashMap<String, Long> seconds) {
        vault.atomic(() -> {
            ZoneId zone = zone();
            long cursor = idleStart(clock(), through, zone);
            if (cursor != capturedSince || seconds.isEmpty()) throw Issue.CLOCK_CHANGED.state();
            Map<String, JSONObject> changed = new LinkedHashMap<>();
            for (Map.Entry<String, Long> part : seconds.entrySet()) {
                long amount = part.getValue();
                if (amount < 1 || amount > (through - cursor) / 1000) throw Issue.OVER_TIME.invalid();
                String topic = canonical(part.getKey());
                long from = cursor, end = from + amount * 1000;
                while (cursor < end) {
                    LocalDate date = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate();
                    long next = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
                    long until = Math.min(end, next);
                    // As on the web, allocate rounded seconds cumulatively so they add up exactly.
                    long credit = (until - from) / 1000 - (cursor - from) / 1000;
                    if (credit > 0) {
                        JSONObject day = changed.computeIfAbsent(date.toString(), this::day);
                        JSONObject edit = obj("kind", "ADD", "seconds", credit, "start", cursor);
                        if (until != cursor + credit * 1000) set(edit, "intervalEnd", until);
                        append(day, topic, edit);
                    }
                    cursor = until;
                }
            }
            changed.forEach((date, data) -> vault.put(prefix + date, data));
            JSONObject nextClock = obj("since", cursor, "recordedUntil", cursor);
            if (PhoneClock.sharing(this) || cursor < idleStart(cursor, through, zone)) set(nextClock, "transferred", true);
            vault.put("clock/" + profile, nextClock);
        });
    }

    void acceptDay(String date, JSONArray rows) {
        vault.atomic(() -> {
            JSONObject old = day(date), fresh = obj();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject item = rows.optJSONObject(i);
                String id = item.optString("topicId");
                if (fresh.has(id) || id.isEmpty() || !item.has("revision")) {
                    throw Issue.AMBIGUOUS.invalid();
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

    boolean pendingTime() {
        for (Pending item : pending()) {
            JSONArray queue = item.slot.optJSONArray("queue");
            for (int i = 0; i < queue.length(); i++) {
                if ("ADD".equals(queue.optJSONObject(i).optString("kind"))) return true;
            }
        }
        return false;
    }

    JSONObject prepare(String date, String topic) { return prepare(date, topic, false); }

    JSONObject prepare(String date, String topic, boolean idleOnly) {
        JSONObject request = obj();
        if (topic.startsWith("-")) return request;
        vault.atomic(() -> {
            JSONObject day = day(date), row = day.optJSONObject(topic);
            if (count(row) == 0 || row.has("conflict")) return;
            JSONObject first = row.optJSONArray("queue").optJSONObject(0);
            // Do not send, skip over or mark unrelated edits as sent.
            if (idleOnly && (row.has("rejected") || !"ADD".equals(first.optString("kind")))) return;
            for (String key : keys(first)) set(request, key, first.opt(key));
            request.remove("captureFile");
            request.remove("measurement"); // Local ownership metadata only.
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
                    || !reply.has("revision") || !reply.has("applied")) throw Issue.INCOMPLETE.state();
            if (count(row) == 0) return;
            JSONArray queue = row.optJSONArray("queue");
            if (!queue.optJSONObject(0).optString("operation").equals(request.optString("operation"))) return;
            row.remove("sent");
            if (reply.optBoolean("applied")) {
                Measurements.acknowledged(this, date, topic, queue.optJSONObject(0), remote);
                removeFirst(queue);
                // Even a successful replay may be followed by a newer edit in a browser.
                if (queue.length() > 0 && !reply.optString("revision").equals(remote.optString("revision"))) {
                    set(row, "conflict", remote);
                } else {
                    set(row, "base", remote);
                }
                if (queue.length() == 0 && remote.optLong("id") == 0) day.remove(topic);
            } else if (reply.optBoolean("overlap")) {
                set(row, "overlap", true);
                set(row, "conflict", remote);
            } else if (additionsOnly(queue, remote) && remote.optLong("id") != 0 &&
                    (base(row).optLong("id") == 0 || base(row).optLong("id") == remote.optLong("id"))) {
                // Retry only deltas against the latest snapshot. Never rebase a replacement note.
                set(row, "base", remote);
            } else {
                set(row, "conflict", remote);
            }
            vault.put(prefix + date, day);
        });
    }

    private static boolean additionsOnly(JSONArray queue, JSONObject remote) {
        String note = remote.optString("note");
        for (int i = 0; i < queue.length(); i++) {
            JSONObject edit = queue.optJSONObject(i);
            if ("ADD".equals(edit.optString("kind"))) continue;
            if ("VISIT".equals(edit.optString("kind"))) continue;
            if ("FILE".equals(edit.optString("kind")) && edit.optBoolean("captureFile")) continue;
            if ("APPEND".equals(edit.optString("kind"))) {
                note = Captures.join(note, edit.optString("note"));
                if (note.length() > 65536) return false;
                continue;
            }
            if (!"FOOD".equals(edit.optString("kind"))) return false;
            try {
                Food.check(note, edit.optString("note"));
                note = Food.append(note, edit.optString("note"));
            } catch (IllegalArgumentException invalid) { return false; }
        }
        return true;
    }

    private void removeFirst(JSONArray queue) {
        JSONObject removed = (JSONObject) queue.remove(0);
        if ("FILE".equals(removed.optString("kind"))) vault.write("file/" + removed.optString("operation"), null);
    }

    static long endOf(JSONObject add) {
        return add.optLong("intervalEnd", add.optLong("start") + add.optLong("seconds") * 1000);
    }

    private void discardQueue(JSONObject row) {
        JSONArray queue = row.optJSONArray("queue");
        // A discarded offline addition is no longer a lower bound. Keep "since" until a
        // fresh response arrives. adopt() still checks every other pending interval.
        if (PhoneClock.sharing(this)) {
            JSONObject current = clock();
            for (int i = 0; i < queue.length(); i++) {
                JSONObject edit = queue.optJSONObject(i);
                if ("ADD".equals(edit.optString("kind")) && endOf(edit) == current.optLong("recordedUntil")) {
                    current.remove("recordedUntil");
                    vault.put("clock/" + profile, current);
                    break;
                }
            }
        }
        while (queue.length() != 0) removeFirst(queue);
    }

    // A missing topic or a rejected file should not leave an unremovable queue.
    // An ambiguous network failure is never treated as a refusal.
    void rejected(JSONObject request, JSONObject reason) {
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
                throw Issue.ENTRY_CHANGED.state();
            }
            discardQueue(row);
            row.remove("rejected");
            if (base(row).optLong("id") == 0) day.remove(item.topic);
            vault.put(prefix + item.date, day);
        });
    }

    void resolve(Pending item, boolean useLocal) {
        vault.atomic(() -> {
            JSONObject day = day(item.date), row = day.optJSONObject(item.topic);
            if (row == null || !row.has("conflict") || !version(row).equals(version(item.slot))) {
                throw Issue.ENTRY_CHANGED.state();
            }
            JSONObject remote = (JSONObject) row.remove("conflict");
            if (row.remove("overlap") != null && useLocal) {
                set(row.optJSONArray("queue").optJSONObject(0), "approvedOverlap", remote.optString("revision"));
            }
            if (!useLocal) discardQueue(row);
            else if (remote.optLong("id") == 0 && "FILE".equals(row.optJSONArray("queue").optJSONObject(0).optString("kind"))) {
                throw Issue.RESTORE_ATTACHMENT.state();
            }
            set(row, "base", remote);
            if (count(row) == 0 && remote.optLong("id") == 0) day.remove(item.topic);
            vault.put(prefix + item.date, day);
        });
    }
}
