package com.turkerozturk.dtt.mobile;

import android.content.Context;

import org.json.JSONObject;
import javax.net.ssl.SSLException;

import static com.turkerozturk.dtt.mobile.Json.obj;

/** Store facts instead of translated sync messages. Do not persist raw network exceptions. */
final class SyncStatus {
    private SyncStatus() {}

    static JSONObject failure(Exception error) {
        if (Issue.find(error.getMessage()) == Issue.CATALOG_STORAGE)
            return obj("issue", Issue.CATALOG_STORAGE.name(), "diagnostic", CatalogCache.diagnostic(error));
        if (error instanceof MobileApi.Failure api) {
            return obj("issue", api.issue.name(), "http", api.status);
        }
        Issue issue = error instanceof SSLException ? Issue.TLS : Issue.find(error.getMessage());
        return obj("issue", (issue != null ? issue : Issue.OFFLINE).name());
    }

    static String describe(Context c, JSONObject result) {
        if (result.has("sentCount")) {
            String text = c.getString(R.string.sync_totals, result.optInt("sentCount"), result.optInt("pendingCount"));
            JSONObject problem = result.optJSONObject("problem");
            if (problem != null) {
                text += "\n" + problem.optString("date") + " · #" + problem.optString("topic") + " · " + describe(c, problem);
            }
            if (result.optInt("pendingWatches") > 0)
                text += "\n" + c.getString(R.string.watch_pending, result.optInt("pendingWatches"));
            if (result.optInt("skippedHealth") > 0) text += "\n" + c.getString(R.string.health_skipped);
            return text;
        }
        Issue issue = Issue.find(result.optString("issue"));
        if (issue == null) return c.getString(result.has("message") ? R.string.legacy_sync : R.string.local_only);
        if (issue == Issue.CATALOG_STORAGE) return c.getString(issue.label) + " · " + result.optString("diagnostic");
        int http = result.optInt("http");
        return c.getString(issue.label) + (http > 0 ? " (HTTP " + http + ")" : "");
    }

    static String rejection(Context c, JSONObject slot) {
        JSONObject reason = slot.optJSONObject("rejected");
        // Version 0.1 stored Turkish sentences. Preserve the queue and its original HTTP status.
        if (reason == null) {
            String old = slot.optString("rejected");
            for (int status : new int[]{400, 404, 413}) {
                if (old.endsWith("(HTTP " + status + ")")) return describe(c, failure(MobileApi.error(status, "apply")));
            }
            return c.getString(R.string.server_refused);
        }
        return describe(c, reason);
    }
}
