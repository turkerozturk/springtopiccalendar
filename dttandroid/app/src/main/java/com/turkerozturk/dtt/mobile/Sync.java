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

    static JSONObject run(Journal journal, boolean refreshCatalog, BooleanSupplier stopped) throws IOException {
        JSONObject config = journal.config();
        MobileApi api = new MobileApi(config);
        JSONObject info = api.test();
        if (!info.optString("zone").equals(config.optString("zone"))) {
            throw new MobileApi.Failure(0, Issue.ZONE_CHANGED);
        }
        Vault vault = journal.vault;
        PhoneClock.cache(journal, info.optJSONObject("idle"));
        JSONObject problem = null;
        JSONObject drafts = journal.drafts();
        java.util.Map<String, Long> resolved = new java.util.LinkedHashMap<>();
        // Do not publish a cancelled picker or an unfinished form. Send only topics with saved entries.
        for (Journal.Pending item : journal.pending()) {
            if (!drafts.has(item.topic) || resolved.containsKey(item.topic)) continue;
            if (stopped.getAsBoolean()) throw new IOException();
            try {
                resolved.put(item.topic, api.createTopic(drafts.optJSONObject(item.topic)));
            } catch (MobileApi.Failure e) {
                if (e.status == 401 || e.status == 403 || e.status == 412 || e.status >= 500) throw e;
                problem = SyncStatus.failure(e);
                if (e.status == 409 || e.status == 400) {
                    // Keep the queue available for an explicit choice, even for a previous day.
                    JSONObject edit = item.slot.optJSONArray("queue").optJSONObject(0);
                    journal.rejected(obj("operation", edit.optString("operation"),
                            "date", item.date, "topicId", item.topic), problem);
                    refreshCatalog = true;
                }
                set(problem, "date", item.date);
                set(problem, "topic", item.topic);
            }
        }
        JSONObject cached = journal.catalog();
        if (refreshCatalog || !resolved.isEmpty() || !cached.has("topics")
                || (info.optBoolean("foodCatalog") && !cached.has("foods"))
                || (info.optBoolean("topicEmoji") && !cached.has("emoji"))) {
            JSONObject catalog = api.catalog();
            if (info.optBoolean("foodCatalog") && catalog.optJSONObject("foods") == null)
                throw new MobileApi.Failure(0, Issue.CATALOG_INCOMPLETE);
            set(catalog, "at", System.currentTimeMillis());
            new CatalogCache(vault, journal.profile).replace(catalog);
            for (var pair : resolved.entrySet()) {
                try { journal.resolveDraft(pair.getKey(), pair.getValue()); }
                catch (IllegalStateException failure) {
                    if (Issue.find(failure.getMessage()) != Issue.EDIT_CHANGED) throw failure;
                    problem = SyncStatus.failure(failure);
                    set(problem, "topic", pair.getKey());
                }
            }
        }
        int saved = 0;
        for (Journal.Pending item : journal.pending()) {
            int retries = 0;
            // A locked or missing topic must not block the other days and topics.
            while (saved < MAX_BATCH && retries < 2) {
                if (stopped.getAsBoolean()) throw new IOException();
                JSONObject request = journal.prepare(item.date, item.topic);
                if (request.length() == 0) break;
                byte[] file = null;
                if ("FILE".equals(request.optString("kind"))) {
                    file = vault.read("file/" + request.optString("operation"));
                    if (file == null) throw new MobileApi.Failure(0, Issue.FILE_MISSING);
                }
                try {
                    JSONObject reply = api.apply(request, file);
                    journal.acknowledge(request, reply);
                    if (reply.optBoolean("applied")) { saved++; retries = 0; }
                    else retries++;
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
        String date = journal.today();
        journal.acceptDay(date, api.day(date));
        int remaining = journal.pending().size();
        JSONObject result = obj("at", System.currentTimeMillis(), "sentCount", saved, "pendingCount", remaining);
        if (problem != null) set(result, "problem", problem);
        vault.put("sync/" + journal.profile, result);
        generation++;
        return result;
    }
}
