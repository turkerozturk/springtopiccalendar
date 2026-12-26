package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static com.turkerozturk.dtt.mobile.Json.*;

class ProfileDocument {
    // Leave room for IV/tag on older hardware providers. SQLite chunking alone happens after encryption.
    private static final int PART = 3072, SMALL_PART = 768, LEGACY_PART = 32768, LIMIT = 48 * 1024 * 1024;
    private final Vault vault;
    private final String key, prefix;

    ProfileDocument(Vault vault, String name, String profile) {
        this.vault = vault;
        key = name + "/" + profile;
        prefix = name + "-parts/" + profile + "/";
    }

    JSONObject read() {
        synchronized (vault) {
            byte[] data = bytes();
            return data == null ? obj() : parse(new String(data, StandardCharsets.UTF_8));
        }
    }

    private byte[] bytes() {
        byte[] raw = vault.read(key);
        if (raw == null) return null;
        JSONObject header = parse(new String(raw, StandardCharsets.UTF_8));
        if (!header.has("chunks")) return raw;
        int count = header.optInt("chunks");
        String version = header.optString("version");
        int size = header.optInt("partSize", LEGACY_PART);
        if (size <= 0 || size > LEGACY_PART || count < 1 || count > LIMIT / size + 1 || version.isEmpty())
            throw Issue.CATALOG_INVALID.invalid();
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        for (int i = 0; i < count; i++) {
            byte[] part = vault.read(prefix + version + "/" + i);
            if (part == null || part.length > size || (i < count - 1 && part.length != size))
                throw Issue.CATALOG_INCOMPLETE.invalid();
            data.write(part, 0, part.length);
        }
        if (!header.optBoolean("gzip")) return data.toByteArray();
        try (var input = new GZIPInputStream(new ByteArrayInputStream(data.toByteArray()))) {
            return MobileApi.read(input, LIMIT);
        } catch (IOException error) { throw Issue.CATALOG_INCOMPLETE.state(error); }
    }

    private static byte[] compress(byte[] raw) {
        var out = new ByteArrayOutputStream();
        try (var zip = new GZIPOutputStream(out)) {
            zip.write(raw);
        } catch (IOException error) { throw Issue.STORAGE_ACCESS.state(error); }
        return out.toByteArray();
    }

    void replace(JSONObject document) {
        byte[] raw = document.toString().getBytes(StandardCharsets.UTF_8);
        if (raw.length > LIMIT) throw Issue.TOO_LARGE.invalid();
        byte[] packed = raw.length > PART ? compress(raw) : raw;
        try {
            store(raw, packed, PART);
        } catch (RuntimeException failure) {
            // Some old devices accept only short messages. The first transaction already rolled back.
            Issue issue = Issue.find(failure.getMessage());
            if (packed.length <= SMALL_PART || (issue != Issue.STORAGE_ACCESS && issue != Issue.CATALOG_INCOMPLETE
                    && !(failure instanceof java.security.ProviderException))) throw failure;
            store(raw, raw == packed ? compress(raw) : packed, SMALL_PART);
        }
    }

    private void store(byte[] raw, byte[] packed, int size) {
        vault.atomic(() -> {
            clear();
            if (raw.length <= size) {
                vault.write(key, raw);
            } else {
                String version = UUID.randomUUID().toString();
                int count = 0;
                for (int i = 0; i < packed.length; i += size) {
                    vault.write(prefix + version + "/" + count++, Arrays.copyOfRange(packed, i, Math.min(i + size, packed.length)));
                }
                vault.put(key, obj("version", version, "chunks", count, "partSize", size, "gzip", true));
            }
            // Read back from SQLite before commit. Do not use the catalog's tolerant UI fallback here.
            if (!Arrays.equals(raw, bytes())) throw Issue.CATALOG_INCOMPLETE.state();
        });
    }

    // Called inside the refresh or profile removal transaction.
    void clear() {
        for (String part : vault.keys(prefix)) vault.write(part, null);
        vault.write(key, null);
    }
}
