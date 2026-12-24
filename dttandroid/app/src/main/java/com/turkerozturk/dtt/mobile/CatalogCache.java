package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static com.turkerozturk.dtt.mobile.Json.*;

/** The catalog is replaceable. Keep its recovery independent of entries, credentials and files. */
final class CatalogCache {
    // DeviceVault splits SQLite blobs only AFTER encryption. Bound each Keystore operation here too.
    private static final int PART = 32 * 1024;
    private final Vault vault;
    private final String key, prefix;

    CatalogCache(Vault vault, String profile) {
        this.vault = vault;
        key = "catalog/" + profile;
        prefix = "catalog-parts/" + profile + "/";
    }

    JSONObject read() {
        try {
            synchronized (vault) {
                JSONObject header = vault.get(key);
                if (!header.has("chunks")) return header; // Original format, also used for small catalogs.
                int count = header.optInt("chunks");
                String version = header.optString("version");
                if (count < 1 || version.isEmpty()) throw Issue.CATALOG_INVALID.invalid();
                ByteArrayOutputStream json = new ByteArrayOutputStream();
                for (int i = 0; i < count; i++) {
                    byte[] bytes = vault.read(prefix + version + "/" + i);
                    if (bytes == null || (i < count - 1 && bytes.length != PART)) throw Issue.CATALOG_INCOMPLETE.invalid();
                    json.write(bytes, 0, bytes.length);
                }
                return parse(new String(json.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (IllegalStateException | IllegalArgumentException | java.security.ProviderException
                 | android.database.sqlite.SQLiteException failure) {
            // Never discard the previous bytes on a failed read. The next refresh replaces them atomically.
            return obj("unavailable", true);
        }
    }

    void replace(JSONObject catalog) {
        byte[] data = catalog.toString().getBytes(StandardCharsets.UTF_8);
        vault.atomic(() -> {
            clear();
            if (data.length <= PART) {
                vault.write(key, data);
                return;
            }
            String version = UUID.randomUUID().toString();
            int count = 0;
            for (int i = 0; i < data.length; i += PART) {
                vault.write(prefix + version + "/" + count++, Arrays.copyOfRange(data, i, Math.min(i + PART, data.length)));
            }
            vault.put(key, obj("version", version, "chunks", count));
        });
    }

    // Called inside the refresh or profile removal transaction.
    void clear() {
        for (String part : vault.keys(prefix)) vault.write(part, null);
        vault.write(key, null);
    }
}
