package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import static com.turkerozturk.dtt.mobile.Json.obj;

/** The catalog is replaceable. Keep its recovery independent of entries, credentials and files. */
final class CatalogCache extends ProfileDocument {
    CatalogCache(Vault vault, String profile) { super(vault, "catalog", profile); }

    static String diagnostic(Throwable failure) {
        // A stable diagnostic for old phones, without server addresses, keys or topic data.
        for (int i = 0; i < 5 && failure.getCause() != null; i++) failure = failure.getCause();
        Issue known = Issue.find(failure.getMessage());
        return known == null ? failure.getClass().getSimpleName() : known.name();
    }

    @Override JSONObject read() {
        try {
            return super.read();
        } catch (RuntimeException failure) {
            return obj("unavailable", true, "diagnostic", diagnostic(failure));
        }
    }

    @Override void replace(JSONObject catalog) {
        try {
            super.replace(catalog);
        } catch (RuntimeException failure) {
            throw Issue.CATALOG_STORAGE.state(failure);
        }
    }
}
