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
        });
    }

    static String run(Journal journal, boolean refreshCatalog, BooleanSupplier stopped) throws IOException {
        JSONObject config = journal.config();
        MobileApi api = new MobileApi(config);
        JSONObject info = api.test();
        if (!info.optString("zone").equals(config.optString("zone"))) {
            throw new MobileApi.Failure(0, "Sunucunun saat dilimi değişti. Profili kontrol et.");
        }
        Vault vault = journal.vault;
        if (refreshCatalog || !journal.catalog().has("topics")) {
            JSONObject catalog = api.catalog();
            set(catalog, "at", System.currentTimeMillis());
            vault.put("catalog/" + journal.profile, catalog);
        }
        int saved = 0;
        String problem = "";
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
                    if (file == null) throw new MobileApi.Failure(0, "Bekleyen dosya bulunamadı.");
                }
                try {
                    JSONObject reply = api.apply(request, file);
                    journal.acknowledge(request, reply);
                    if (reply.optBoolean("applied")) { saved++; retries = 0; }
                    else retries++;
                } catch (MobileApi.Failure e) {
                    if (e.status == 401 || e.status == 403 || e.status == 412 || e.status >= 500) throw e;
                    if (e.status == 400 || e.status == 404 || e.status == 413) journal.rejected(request, e.getMessage());
                    problem = item.date + " · #" + item.topic + " · " + e.getMessage();
                    break;
                }
            }
        }
        String date = journal.today();
        journal.acceptDay(date, api.day(date));
        int remaining = journal.pending().size();
        String message = saved + " işlem aktarıldı · " + remaining + " kayıt bekliyor";
        if (!problem.isEmpty()) message += "\n" + problem;
        vault.put("sync/" + journal.profile, obj("at", System.currentTimeMillis(), "message", message));
        generation++;
        return message;
    }
}
