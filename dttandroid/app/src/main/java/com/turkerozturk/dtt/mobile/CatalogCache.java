package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import static com.turkerozturk.dtt.mobile.Json.obj;

/** The catalog is replaceable. Keep its recovery independent of entries, credentials and files. */
final class CatalogCache extends ProfileDocument {
    CatalogCache(Vault vault, String profile) { super(vault, "catalog", profile); }

    @Override JSONObject read() {
        try {
            return super.read();
        } catch (IllegalStateException | IllegalArgumentException | java.security.ProviderException
                 | android.database.sqlite.SQLiteException failure) {
            // Never discard the previous bytes on a failed read. The next refresh replaces them atomically.
            return obj("unavailable", true);
        }
    }
}
