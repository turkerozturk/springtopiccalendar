package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;

import static com.turkerozturk.dtt.mobile.Json.*;

/** One writer per process. Foreground sync, connection tests and network jobs use this same executor. */
final class Sync {
    static final ExecutorService worker = Executors.newSingleThreadExecutor();
    static volatile long generation;
    private static final int MAX_BATCH = 200;

    static void pair(Vault vault, String profile, JSONObject config) throws IOException {
        JSONObject info = new MobileApi(config).test();
        set(config, "database", info.optString("database"));
        set(config, "zone", info.optString("zone"));
        set(config, "limit", info.optInt("maxFileMiB", 8));
        vault.atomic(() -> {
            vault.put("server/" + profile, config);
            if (!vault.get("clock/" + profile).has("since")) {
                vault.put("clock/" + profile, obj("since", System.currentTimeMillis()));
            }
            vault.put("active", obj("profile", profile));
            PhoneClock.cache(new Journal(vault, profile), info.optJSONObject("idle"));
        });
    }

    static JSONObject run(Journal journal, boolean refreshCatalog, boolean manual, BooleanSupplier stopped) throws IOException {
        JSONObject config = journal.config();
        MobileApi api = new MobileApi(config);
        PhoneClock phone = PhoneClock.sharing(journal) ? new PhoneClock(journal) : null;
        long expected = phone == null ? 0 : phone.start(System.currentTimeMillis());
        JSONObject info = api.test();
        boolean shared = phone != null && info.optBoolean("sharedIdle");
        if (shared && journal.pendingTime() && !PhoneClock.recent(info.optJSONObject("idle"), System.currentTimeMillis()))
            throw new MobileApi.Failure(0, Issue.CLOCK_CHANGED);
        if (!info.optString("zone").equals(config.optString("zone"))) {
            throw new MobileApi.Failure(0, Issue.ZONE_CHANGED);
        }
        Vault vault = journal.vault;
        PhoneClock.cache(journal, info.optJSONObject("idle"));
        JSONObject problem = null;
        JSONObject drafts = journal.drafts();
        java.util.Map<String, Long> resolved = new java.util.LinkedHashMap<>();
        // A confirmed topic upload can publish a draft even if it has no daily entries.
        var pendingDrafts = new java.util.LinkedHashMap<String, Journal.Pending>();
        for (Journal.Pending item : journal.pending()) {
            if (drafts.has(item.topic)) pendingDrafts.putIfAbsent(item.topic, item);
        }
        TopicOutbox photos = journal.photos();
        var queued = photos.list();
        for (JSONObject file : queued) {
            String local = file.optString("topic");
            if (drafts.has(local)) pendingDrafts.putIfAbsent(local, null);
        }
        // A confirmed quick food with no amount has no entry to trigger creation.
        for (String local : Journal.keys(drafts))
            if (drafts.optJSONObject(local).optBoolean("publish")) pendingDrafts.putIfAbsent(local, null);
        for (var pair : pendingDrafts.entrySet()) {
            String local = pair.getKey();
            Journal.Pending item = pair.getValue();
            if (stopped.getAsBoolean()) throw new IOException();
            try {
                resolved.put(local, api.createTopic(journal.sending(local, true)));
            } catch (MobileApi.Failure e) {
                if (e.status == 401 || e.status == 412 || e.status >= 500) throw e;
                problem = SyncStatus.failure(e);
                set(problem, "topic", local);
                if (e.status == 400 || e.status == 403 || e.status == 404 || e.status == 409) {
                    journal.sending(local, false);
                    for (JSONObject file : queued) if (local.equals(file.optString("topic")))
                        photos.problem(file.optString("operation"), problem);
                    if (item != null) {
                        JSONObject edit = item.slot.optJSONArray("queue").optJSONObject(0);
                        journal.rejected(obj("operation", edit.optString("operation"),
                                "date", item.date, "topicId", local), problem);
                        set(problem, "date", item.date);
                    }
                    refreshCatalog = true;
                }
            }
        }
        JSONObject cached = journal.catalog();
        if (refreshCatalog || !resolved.isEmpty() || !cached.has("topics")
                || (info.optBoolean("placeCatalog") && !cached.has("places"))
                || (info.optBoolean("foodCatalog") && !cached.has("foods"))
                || (info.optBoolean("topicEmoji") && !cached.has("emoji"))) {
            JSONObject catalog = api.catalog();
            if ((info.optBoolean("foodCatalog") && catalog.optJSONObject("foods") == null)
                    || (info.optBoolean("placeCatalog") && catalog.optJSONObject("places") == null))
                throw new MobileApi.Failure(0, Issue.CATALOG_INCOMPLETE);
            set(catalog, "at", System.currentTimeMillis());
            new CatalogCache(vault, journal.profile).replace(catalog);
            Visits.catalogGeneration++;
            for (var pair : resolved.entrySet()) {
                try { journal.resolveDraft(pair.getKey(), pair.getValue()); }
                catch (IllegalStateException failure) {
                    if (Issue.find(failure.getMessage()) != Issue.EDIT_CHANGED) throw failure;
                    problem = SyncStatus.failure(failure);
                    set(problem, "topic", pair.getKey());
                }
            }
        }
        Upload upload = upload(journal, api, false, shared, stopped, problem);
        problem = upload.problem;
        TimerBook watches = new TimerBook(journal);
        boolean timers = info.optBoolean("stopwatches") && (manual || watches.automatic());
        if (timers && !stopped.getAsBoolean()) {
            try {
                watches.exchange(api, null, manual, false);
            } catch (IOException | IllegalArgumentException | IllegalStateException failure) {
                if (problem == null) problem = SyncStatus.failure(failure);
            }
        }
        String date = journal.today();
        journal.acceptDay(date, api.day(date));
        if (timers) watches.dayRead();
        if (shared && !stopped.getAsBoolean()) {
            try {
                JSONObject latest = upload.sentTime || timers ? api.test() : info;
                JSONObject web = latest.optJSONObject("idle");
                PhoneClock.cache(journal, web);
                phone.follow(web, expected, System.currentTimeMillis());
            } catch (IOException ignored) { /* Receipts are durable. The foreground poll will retry. */ }
        }
        int sent = upload.saved;
        for (JSONObject file : photos.list()) {
            if (stopped.getAsBoolean()) throw new IOException();
            if (sent >= MAX_BATCH) break;
            if (file.optString("topic").startsWith("-")) continue;
            try {
                if (photos.send(file, (meta, bytes) -> api.topic("upload", meta, bytes).optLong("id"))) sent++;
            } catch (MobileApi.Failure e) {
                if (e.status == 401 || e.status == 412 || e.status >= 500) throw e;
                JSONObject reason = SyncStatus.failure(e);
                set(reason, "topic", file.optString("topic"));
                photos.problem(file.optString("operation"), reason);
                if (problem == null) problem = reason;
            }
        }
        int remaining = journal.pendingCount();
        JSONObject result = obj("at", System.currentTimeMillis(), "sentCount", sent, "pendingCount", remaining);
        if (watches.waiting() > 0) set(result, "pendingWatches", watches.waiting());
        if (problem != null) set(result, "problem", problem);
        vault.put("sync/" + journal.profile, result);
        generation++;
        return result;
    }

    // Same worker and receipts as full sync. Never publish a draft or other edit here.
    static void flushIdle(Journal journal) throws IOException {
        if (!PhoneClock.sharing(journal) || !journal.profile.equals(Journal.active(journal.vault))
                || !journal.pendingTime()) return;
        MobileApi api = new MobileApi(journal.config());
        JSONObject info = api.test();
        if (!info.optBoolean("sharedIdle") || !journal.zone().getId().equals(info.optString("zone"))
                || !PhoneClock.recent(info.optJSONObject("idle"), System.currentTimeMillis())) return;
        upload(journal, api, true, true, () -> false, null);
    }

    private static final class Upload {
        final int saved;
        final boolean sentTime;
        final JSONObject problem;
        Upload(int saved, boolean sentTime, JSONObject problem) {
            this.saved = saved;
            this.sentTime = sentTime;
            this.problem = problem;
        }
    }

    private static Upload upload(Journal journal, MobileApi api, boolean idleOnly, boolean shared,
                                 BooleanSupplier stopped, JSONObject problem) throws IOException {
        int saved = 0;
        boolean sentTime = false;
        for (Journal.Pending item : journal.pending()) {
            int retries = 0;
            // A locked or missing topic must not block the other days and topics.
            while (saved < MAX_BATCH && retries < 2) {
                if (stopped.getAsBoolean()) throw new IOException();
                if (idleOnly && (!PhoneClock.sharing(journal) || !journal.profile.equals(Journal.active(journal.vault))))
                    return new Upload(saved, sentTime, problem);
                JSONObject request = journal.prepare(item.date, item.topic, idleOnly);
                if (request.length() == 0) break;
                byte[] file = null;
                if ("FILE".equals(request.optString("kind"))) {
                    file = journal.vault.read("file/" + request.optString("operation"));
                    if (file == null) throw new MobileApi.Failure(0, Issue.FILE_MISSING);
                }
                try {
                    JSONObject reply = api.apply(request, file, shared);
                    journal.acknowledge(request, reply);
                    if (reply.optBoolean("applied")) {
                        sentTime |= "ADD".equals(request.optString("kind"));
                        saved++;
                        retries = 0;
                    }
                    else retries++;
                    if (idleOnly) generation++;
                } catch (MobileApi.Failure e) {
                    if (e.status == 401 || e.status == 403 || e.status == 412 || e.status >= 500) throw e;
                    if (e.status == 400 || e.status == 404 || e.status == 413) journal.rejected(request, SyncStatus.failure(e));
                    problem = SyncStatus.failure(e);
                    set(problem, "date", item.date);
                    set(problem, "topic", item.topic);
                    break;
                }
            }
        }
        return new Upload(saved, sentTime, problem);
    }
}
