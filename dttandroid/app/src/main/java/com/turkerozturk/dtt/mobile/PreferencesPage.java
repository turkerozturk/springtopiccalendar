package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;

import org.json.JSONObject;

import java.util.UUID;

import static com.turkerozturk.dtt.mobile.Json.*;
import static com.turkerozturk.dtt.mobile.Screen.*;

final class PreferencesPage {
    private final MainActivity a;
    PreferencesPage(MainActivity activity) { a = activity; }

    void render() {
        LinearLayout servers = a.card(a.content);
        a.title(servers, "Sunucular");
        if (!a.paired()) {
            a.info(servers, "Önce bağlantıyı test et ve ilk konu listesini indir. Ardından kayıt için ağa gerek yok.");
        }
        for (String key : a.vault.keys("server/")) {
            String id = key.substring(7);
            JSONObject server = a.vault.get(key);
            boolean active = id.equals(a.journal.profile);
            a.gap(servers, 12);
            servers.addView(a.text((active ? "✓  " : "") + server.optString("name"), 17, GREEN, true));
            a.info(servers, server.optString("url") + "\n" + server.optString("zone") + "  ·  "
                    + (server.optBoolean("auto") ? "Otomatik" : "Elle") + "  ·  " + new Journal(a.vault, id).pending().size() + " bekleyen");
            a.pair(servers, a.soft(active ? "Test et" : "Seç", () -> {
                if (active) test(server, a::toast);
                else {
                    a.vault.put("active", obj("profile", id));
                    a.bind();
                    a.show(MainActivity.TODAY);
                    if (server.optBoolean("auto")) a.sync(false, false);
                }
            }), a.soft("Düzenle", () -> form(id, server)));
        }
        a.gap(servers, 14);
        servers.addView(a.primary("＋ Sunucu ekle", () -> form(UUID.randomUUID().toString(), obj())), -1, -2);
        if (a.paired()) servers.addView(a.soft("Bekleyen işlemler", () -> a.show(MainActivity.QUEUE)));
        LinearLayout panel = a.card(a.content);
        a.title(panel, "Boşta kalma hatırlatıcısı");
        JSONObject prefs = a.vault.get("alarm");
        a.info(panel, (prefs.optBoolean("on") ? prefs.optInt("minutes", 15) + " dakikada bir" : "Kapalı")
                + " · " + (IdleAlarm.precise(a) ? "Kesin alarm izni var" : "Android geciktirebilir"));
        a.pair(panel, a.primary("Alarm ayarları", this::alarm),
                a.soft("Ses ve titreşim", this::soundSettings));
        LinearLayout privacy = a.card(a.content);
        a.title(privacy, "Güvenlik");
        a.info(privacy, !a.paired() ? "Henüz sunucu yok." : (a.journal.config().optBoolean("http")
                ? "HTTP · Bağlantı şifresiz. Yalnızca güvendiğin ağda kullan." : "HTTPS · Sistem sertifika doğrulaması açık."));
        privacy.addView(a.soft("Güvenlik durumu", this::security));
    }

    private void form(String id, JSONObject old) {
        boolean existing = old.has("database");
        LinearLayout panel = a.inset(16);
        EditText name = a.input(panel, "Profil adı", old.optString("name"), false);
        EditText url = a.input(panel, "Sunucu adresi", old.optString("url"), false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("http://192.168.1.20:8081");
        EditText key = a.input(panel, existing ? "Yeni anahtar · boşsa korunur" : "DTT_MOBILE_TOKEN", "", false);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        CheckBox local = a.check(panel, "Yerel ağda şifresiz HTTP bağlantısına izin ver", old.optBoolean("http"));
        a.info(panel, "HTTP kullanırsan anahtarı, notları ve web parolanı ağdaki başkaları okuyabilir ya da değiştirebilir.")
                .setTextColor(RED);
        CheckBox auto = a.check(panel, "Bu profili ağ varken otomatik eşitle", old.optBoolean("auto"));
        a.info(panel, "Arka planda da çalışır. HTTP için yalnızca güvenilir ağda veya USB tünelinde aç.");
        TextView state = a.info(panel, "Kaydetmeden önce erişim doğrulanır.");
        java.util.function.Supplier<JSONObject> config = () -> {
            String address = Endpoint.normalize(url.getText().toString(), local.isChecked());
            String token = key.getText().toString().trim();
            if (token.isEmpty()) {
                if (!address.equals(old.optString("url"))) {
                    throw new IllegalArgumentException("Yeni adres için anahtarı gir.");
                }
                token = old.optString("token");
            }
            String label = name.getText().toString().trim();
            return obj("name", label.isEmpty() ? address : label, "url", address, "http", address.startsWith("http:"),
                    "token", token, "database", old.optString("database"), "auto", auto.isChecked());
        };
        panel.addView(a.soft("Bağlantıyı test et", () -> {
            try {
                JSONObject values = config.get();
                state.setText(R.string.connecting);
                test(values, state::setText);
            } catch (IllegalArgumentException invalid) { state.setText(invalid.getMessage()); }
        }));
        Button remove = a.button("Profili sil", PAPER, RED, () -> {});
        if (existing) panel.addView(remove);
        AlertDialog dialog = a.dialog(existing ? "Profili düzenle" : "Yeni bağlantı", panel, "Kaydet ve al", d -> {
            JSONObject values = config.get();
            state.setText(R.string.checking);
            d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            d.setCancelable(false);
            remove.setEnabled(false);
            Sync.worker.execute(() -> {
                try {
                    Sync.pair(a.vault, id, values);
                    a.runOnUiThread(() -> {
                        if (a.isDestroyed()) return;
                        d.dismiss();
                        a.bind();
                        a.show(MainActivity.TODAY);
                        a.sync(true, true);
                    });
                } catch (Exception failure) {
                    a.runOnUiThread(() -> {
                        state.setText(MobileApi.explain(failure));
                        d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        d.setCancelable(true);
                        remove.setEnabled(true);
                    });
                }
            });
        });
        remove.setOnClickListener(v -> a.confirm("Bu profil ve yerel önbelleği silinsin mi? Sunucu verisi korunur.", () -> {
            Journal j = new Journal(a.vault, id);
            if (!j.pending().isEmpty()) { a.toast("Önce bekleyen kayıtları eşitle."); return; }
            remove.setEnabled(false);
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            Sync.worker.execute(() -> {
                a.vault.atomic(() -> {
                    if (!j.pending().isEmpty()) return;
                    for (String prefix : new String[]{"server/", "catalog/", "clock/", "sync/"}) a.vault.put(prefix + id, null);
                    for (String row : a.vault.keys("day/" + id + "/")) a.vault.put(row, null);
                    if (Journal.active(a.vault).equals(id)) {
                        var remaining = a.vault.keys("server/");
                        a.vault.put("active", remaining.isEmpty() ? null : obj("profile", remaining.get(0).substring(7)));
                    }
                });
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed()) {
                        dialog.dismiss();
                        if (!j.pending().isEmpty()) a.toast("Önce bekleyen kayıtları eşitle.");
                        a.bind();
                        a.show(MainActivity.SETTINGS);
                    }
                });
            });
        }));
    }

    private void test(JSONObject values, java.util.function.Consumer<String> result) {
        Sync.worker.execute(() -> {
            try {
                JSONObject info = new MobileApi(values).test();
                a.runOnUiThread(() -> result.accept("Bağlantı başarılı · " + info.optString("today") + " · " + info.optString("zone")));
            } catch (Exception failure) { a.runOnUiThread(() -> result.accept(MobileApi.explain(failure))); }
        });
    }

    private void alarm() {
        JSONObject old = a.vault.get("alarm");
        LinearLayout panel = a.inset(18);
        CheckBox enabled = a.check(panel, "Telefon kilitliyken de hatırlat", old.optBoolean("on"));
        EditText minutes = a.input(panel, "Hatırlatma aralığı · dakika", old.optString("minutes", "15"), false);
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        a.info(panel, "Yalnızca seçili profil. Ses, telefonun bildirim kanalından ayarlanır. Bugün ekranından veya bildirimden bu turu susturabilirsin.");
        if (Build.VERSION.SDK_INT >= 31 && !IdleAlarm.precise(a)) {
            panel.addView(a.soft("Kesin alarm iznini aç", () -> open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + a.getPackageName())))));
        }
        a.dialog("Alarm", panel, "Kaydet", d -> {
            String input = minutes.getText().toString();
            if (!input.matches("[0-9]{1,4}") || Integer.parseInt(input) < 1 || Integer.parseInt(input) > 1440) {
                throw new IllegalArgumentException("1–1440 dakika gir.");
            }
            a.vault.put("alarm", obj("on", enabled.isChecked(), "minutes", Integer.parseInt(input)));
            d.dismiss();
            if (enabled.isChecked() && !a.getSystemService(NotificationManager.class).areNotificationsEnabled()) {
                if (Build.VERSION.SDK_INT >= 33) a.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);
                else soundSettings();
            }
            IdleAlarm.reschedule(a);
            a.show(MainActivity.SETTINGS);
        });
    }

    private void open(Intent intent) {
        try { a.startActivity(intent); }
        catch (android.content.ActivityNotFoundException e) { a.toast("Telefonun sistem ayarlarından izinleri kontrol et."); }
    }

    private void soundSettings() {
        open(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, IdleAlarm.CHANNEL));
    }

    private void security() {
        LinearLayout panel = a.inset(16);
        a.title(panel, "Cihaz");
        a.info(panel, "Kayıtlar, sunucu anahtarları, serbest not ve bekleyen dosyalar Android Keystore anahtarı ve AES-GCM ile korunur. Tarih ve işlem türü gibi depolama etiketleri gizlenmez.");
        a.info(panel, "Uygulama için bulut yedeklemesi kapalıdır. Uygulamayı kaldırmak veya verisini temizlemek bekleyen kayıtları ve yerel notu kaybettirir.");
        a.title(panel, "Bağlantı");
        for (String key : a.vault.keys("server/")) {
            JSONObject s = a.vault.get(key);
            a.info(panel, s.optString("name") + " · " + (s.optBoolean("http") ? "HTTP · Şifresiz" : "HTTPS · Sertifika kontrolü")
                    + (s.optBoolean("auto") ? " · Otomatik" : " · Elle")).setTextColor(s.optBoolean("http") ? RED : GREEN);
        }
        a.info(panel, "Web oturumu ayrı tutulur. Çerezler ve web sitesi verileri Android WebView tarafından yönetilir. İşin bittiğinde web oturumundan çık.");
        a.info(panel, "Kilit ekranını kullan. Uygulama anahtarı açık ekranda çalışan kişilere karşı bir parola değildir.");
        a.dialog("Güvenlik durumu", panel, null, null);
    }
}
