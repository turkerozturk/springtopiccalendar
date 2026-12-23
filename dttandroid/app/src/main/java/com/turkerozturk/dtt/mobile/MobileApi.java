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
            throw new IllegalArgumentException("Mobil anahtar 32–256 harf, rakam, - veya _ içermeli.");
        }
    }

    static class Failure extends IOException {
        final int status;
        Failure(int code, String reason) { super(reason); status = code; }
    }

    static String explain(Exception e) {
        if (e instanceof Failure || e instanceof IllegalArgumentException || e instanceof IllegalStateException)
            return e.getMessage();
        if (e instanceof javax.net.ssl.SSLException) return "HTTPS sertifikası veya bağlantısı doğrulanamadı.";
        return "Bağlantı kurulamadı. Ağ ve sunucu adresini kontrol et. Bekleyen kayıtlar korunuyor.";
    }

    static Failure error(int status, String path) {
        String reason = switch (status) {
            case 401, 403 -> "Sunucu erişimi reddetti. Profildeki mobil anahtarı kontrol et.";
            case 404 -> switch (path) {
                case "apply", "file" -> "Konu bulunamadı veya mobil API kapalı. Bağlantıyı test et ve konu listesini güncelle.";
                default -> "Mobil API bulunamadı. Sunucu adresini, DTT sürümünü ve sunucudaki DTT_MOBILE_TOKEN ayarını kontrol et.";
            };
            case 409 -> "Çakışan işlem kimliği veya birden fazla sunucu kaydı.";
            case 412 -> "Sunucunun veritabanı değişti. Yeni bir profil oluştur.";
            case 413 -> "Dosya sunucu boyut sınırını aşıyor.";
            case 423 -> "Sunucudaki etkin sayacı durdurup tekrar dene.";
            default -> "Sunucu isteği kabul etmedi.";
        };
        return new Failure(status, reason + " (HTTP " + status + ")");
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
            if (type == null || !type.startsWith("application/json")) throw new Failure(0, "Beklenen mobil API bulunamadı.");
            try (InputStream input = c.getInputStream()) {
                return new String(read(input, 24 * 1024 * 1024), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }

    static byte[] read(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n = input.read(buffer)) != -1;) {
            if (n > limit - output.size()) throw new Failure(413, "Boyut sınırı aşıldı.");
            output.write(buffer, 0, n);
        }
        return output.toByteArray();
    }

    JSONObject test() throws IOException {
        JSONObject info = parse(request("info", null, null));
        if (info.optInt("version") != 1 || !info.optString("database").matches("[0-9a-f]{32}") ||
                !ZoneId.getAvailableZoneIds().contains(info.optString("zone"))) {
            throw new Failure(0, "Uyumsuz sunucu sürümü veya saat dilimi.");
        }
        if (!database.isEmpty() && !database.equals(info.optString("database"))) throw error(412, "info");
        return info;
    }

    JSONObject catalog() throws IOException {
        JSONObject result = parse(request("catalog", null, null));
        for (String key : new String[]{"topics", "categories", "groups"}) {
            JSONArray rows = result.optJSONArray(key);
            if (rows == null) throw new Failure(0, "Eksik konu listesi.");
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null || row.optLong("id") <= 0) throw new Failure(0, "Geçersiz konu listesi.");
            }
        }
        return result;
    }

    JSONArray day(String date) throws IOException {
        try { return new JSONArray(request("day?date=" + date, null, null)); }
        catch (JSONException invalid) { throw new Failure(0, "Gün verisi okunamadı."); }
    }

    JSONObject apply(JSONObject change, byte[] file) throws IOException {
        return parse(request(file == null ? "apply" : "file", change, file));
    }
}
