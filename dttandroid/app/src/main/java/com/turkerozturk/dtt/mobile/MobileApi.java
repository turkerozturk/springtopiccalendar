package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.util.Base64;

import static com.turkerozturk.dtt.mobile.Json.parse;

final class MobileApi {
    private final String url;
    private final String token;
    private final String database;

    MobileApi(JSONObject config) {
        url = Endpoint.normalize(config.optString("url"), config.optBoolean("http")) + "/api/mobile/v1/";
        token = config.optString("token");
        database = config.optString("database");
        if (!token.matches("[A-Za-z0-9_-]{32,256}")) {
            throw Issue.KEY_FORMAT.invalid();
        }
    }

    static class Failure extends IOException {
        final int status;
        final Issue issue;
        Failure(int code, Issue issue) {
            super(issue.name());
            status = code;
            this.issue = issue;
        }
    }

    static Failure error(int status, String path) {
        Issue reason = switch (status) {
            case 401, 403 -> Issue.ACCESS_DENIED;
            case 404 -> switch (path) {
                case "apply", "file" -> Issue.MISSING_TOPIC;
                default -> Issue.MISSING_API;
            };
            case 409 -> Issue.CONFLICT;
            case 412 -> Issue.DATABASE_CHANGED;
            case 413 -> Issue.SERVER_SIZE;
            case 423 -> Issue.TIMER_RUNNING;
            default -> Issue.SERVER_REFUSED;
        };
        return new Failure(status, reason);
    }

    private String request(String path, JSONObject change, byte[] file) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
        try {
            c.setConnectTimeout(6000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/json");
            if (!database.isEmpty()) c.setRequestProperty("X-DTT-Database", database);
            if (change != null) {
                byte[] json = change.toString().getBytes(StandardCharsets.UTF_8);
                byte[] body = file == null ? json : file;
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                c.setRequestProperty("Content-Type", file == null ? "application/json" : "application/octet-stream");
                if (file != null) c.setRequestProperty("X-DTT-Change", Base64.getEncoder().encodeToString(json));
                try (OutputStream stream = c.getOutputStream()) { stream.write(body); }
            }
            int status = c.getResponseCode();
            if (status != 200) throw error(status, path);
            String type = c.getContentType();
            if (type == null || !type.startsWith("application/json")) throw new Failure(0, Issue.UNEXPECTED_API);
            try (InputStream input = c.getInputStream()) {
                return new String(read(input, 24 * 1024 * 1024), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = input.read(buffer)) != -1;) {
            if (n > limit - output.size()) throw new Failure(413, Issue.TOO_LARGE);
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    JSONObject test() throws IOException {
        JSONObject info = parse(request("info", null, null));
        if (info.optInt("version") != 1 || !info.optString("database").matches("[0-9a-f]{32}") ||
                !ZoneId.getAvailableZoneIds().contains(info.optString("zone"))) {
            throw new Failure(0, Issue.INCOMPATIBLE);
        }
        if (!database.isEmpty() && !database.equals(info.optString("database"))) throw error(412, "info");
        return info;
    }

    JSONObject catalog() throws IOException {
        JSONObject result = parse(request("catalog", null, null));
        for (String key : new String[]{"topics", "categories", "groups"}) {
            JSONArray rows = result.optJSONArray(key);
            if (rows == null) throw new Failure(0, Issue.CATALOG_INCOMPLETE);
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null || row.optLong("id") <= 0) throw new Failure(0, Issue.CATALOG_INVALID);
            }
        }
        return result;
    }

    JSONArray day(String date) throws IOException {
        try { return new JSONArray(request("day?date=" + date, null, null)); }
        catch (JSONException invalid) { throw new Failure(0, Issue.DAY_INVALID); }
    }

    JSONObject apply(JSONObject change, byte[] file) throws IOException {
        return parse(request(file == null ? "apply" : "file", change, file));
    }
}
