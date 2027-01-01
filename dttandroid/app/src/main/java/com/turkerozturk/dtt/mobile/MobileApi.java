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
            case 401 -> Issue.ACCESS_DENIED;
            case 403 -> path.startsWith("topic/") ? Issue.TOPIC_PERMISSION : Issue.ACCESS_DENIED;
            case 404 -> switch (path) {
                case "apply", "file", "topic/upload" -> Issue.MISSING_TOPIC;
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

    private HttpURLConnection connect(String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url + path).openConnection();
        c.setConnectTimeout(6000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestProperty("Authorization", "Bearer " + token);
        c.setRequestProperty("Accept", "application/json");
        if (!database.isEmpty()) c.setRequestProperty("X-DTT-Database", database);
        return c;
    }

    private String request(String path, JSONObject change, byte[] file) throws IOException {
        return request(path, change, file, false);
    }

    private String request(String path, JSONObject change, byte[] file, boolean sharedIdle) throws IOException {
        HttpURLConnection c = connect(path);
        try {
            if (path.startsWith("idle/") || path.equals("timers")) {
                c.setConnectTimeout(3000);
                c.setReadTimeout(4000);
            }
            if (change != null) {
                if ("apply".equals(path) && change.has("deviceCreatedAt")) {
                    if (change.optLong("deviceCreatedAt") > 0)
                        c.setRequestProperty("X-DTT-Device-Created-At", change.optString("deviceCreatedAt"));
                    change.remove("deviceCreatedAt");
                }
                if ("ADD".equals(change.optString("kind"))) {
                    boolean check = !change.has("approvedOverlap")
                            || !change.optString("revision").equals(change.optString("approvedOverlap"));
                    if (sharedIdle) c.setRequestProperty("X-DTT-Shared-Idle", "true");
                    c.setRequestProperty("X-DTT-Check-Overlap", Boolean.toString(check));
                    change.remove("approvedOverlap");
                    if (change.has("intervalEnd")) {
                        c.setRequestProperty("X-DTT-Interval-End", change.optString("intervalEnd"));
                        change.remove("intervalEnd");
                    }
                }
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
        encodedFilename = info.has("transferMaxMiB");
        serverMiB = Math.max(1, Math.min(1024, info.optInt("transferMaxMiB",128)));
        return info;
    }

    JSONObject contact(JSONObject phone) throws IOException {
        return parse(request("idle/contact", phone, null));
    }

    JSONObject publish(long since, long now, String zone, long expected) throws IOException {
        return parse(request("idle/publish", Json.obj("since", since, "now", now, "zone", zone, "webSince", expected), null));
    }

    JSONObject adjust(JSONObject command) throws IOException {
        return parse(request("coverage",command,null));
    }

    JSONObject timers(JSONObject command) throws IOException {
        return parse(request("timers", command, null));
    }

    JSONObject catalog() throws IOException {
        JSONObject result = parse(request("catalog?reports=true", null, null));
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

    JSONObject apply(JSONObject change, byte[] file, boolean sharedIdle) throws IOException {
        return parse(request(file == null ? "apply" : "file", change, file, sharedIdle));
    }

    JSONObject moveFood(JSONObject command) throws IOException {
        return parse(request("food/move", command, null));
    }

    JSONObject topic(String path, JSONObject body, byte[] file) throws IOException {
        return parse(request("topic/" + path, body, file));
    }

    long createTopic(JSONObject draft) throws IOException {
        long id = parse(request(draft.has("fields") ? "topic/draft" : "topic", draft, null)).optLong("id");
        if (id <= 0) throw new Failure(0, Issue.UNEXPECTED_API);
        return id;
    }

    JSONArray transfers() throws IOException {
        try { return new JSONArray(request("transfer", null, null)); }
        catch (JSONException e) { throw new Failure(0, Issue.UNEXPECTED_API); }
    }

    private static String item(String id) {
        return "transfer/" + java.util.UUID.fromString(id) + "/";
    }

    String sharedText(String id) throws IOException {
        return parse(request(item(id) + "text", null, null)).optString("text");
    }

    void deleteShared(String id) throws IOException {
        request(item(id) + "delete", new JSONObject(), null);
    }

    static final int MAX_FILE = 1024 * 1024 * 1024;
    private int serverMiB = 128; // legacy server
    private boolean encodedFilename;

    int serverMiB() { return serverMiB; }
    static void copy(InputStream input, OutputStream output, long size) throws IOException {
        if (size <= 0 || size > MAX_FILE) throw new Failure(413, Issue.TOO_LARGE);
        byte[] buffer = new byte[65536];
        for (int n; (n = input.read(buffer)) != -1;) {
            if (n > size) throw new IOException();
            output.write(buffer, 0, n);
            size -= n;
        }
        if (size != 0) throw new IOException();
    }

    void send(String name, InputStream input, long size) throws IOException {
        if (size <= 0 || size > (name == null ? 65536 : serverMiB * 1024L * 1024))
            throw new Failure(413, Issue.SERVER_SIZE);
        String path = name == null ? "transfer/text" : encodedFilename ? "transfer/file" :
                "transfer/file?name=" + java.net.URLEncoder.encode(name, "UTF-8");
        HttpURLConnection c = connect(path);
        try {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode((int) size);
            if (name != null && encodedFilename)
                c.setRequestProperty("X-DTT-Filename", Base64.getUrlEncoder().withoutPadding()
                        .encodeToString(name.getBytes(StandardCharsets.UTF_8)));
            c.setRequestProperty("Content-Type", name == null ? "text/plain;charset=UTF-8" : "application/octet-stream");
            try (OutputStream stream = c.getOutputStream()) { copy(input, stream, size); }
            int code = c.getResponseCode();
            if (code == 400) {
                String reason = c.getHeaderField("X-DTT-Transfer-Error");
                if ("file-name".equals(reason)) throw new Failure(code, Issue.TRANSFER_NAME);
                if ("empty".equals(reason)) throw new Failure(code, Issue.TRANSFER_EMPTY);
                if ("length".equals(reason)) throw new Failure(code, Issue.TRANSFER_LENGTH);
            }
            if (code != 200) throw error(code, path);
            try (InputStream result = c.getInputStream()) {
                if (!parse(new String(read(result, 8192), StandardCharsets.UTF_8)).has("id"))
                    throw new Failure(0, Issue.UNEXPECTED_API);
            }
        } finally { c.disconnect(); }
    }

    void download(String id, long size, OutputStream output) throws IOException {
        HttpURLConnection c = connect(item(id) + "file");
        try {
            c.setRequestProperty("Accept", "application/octet-stream");
            if (c.getResponseCode() != 200) throw error(c.getResponseCode(), "transfer");
            if (!"application/octet-stream".equals(c.getContentType()) || c.getContentLengthLong() != size)
                throw new Failure(0, Issue.UNEXPECTED_API);
            try (InputStream input = c.getInputStream()) { copy(input, output, size); }
        } finally { c.disconnect(); }
    }
}
