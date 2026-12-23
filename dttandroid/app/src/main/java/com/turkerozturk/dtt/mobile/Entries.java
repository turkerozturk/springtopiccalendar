package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.*;

import org.json.JSONObject;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;

import static com.turkerozturk.dtt.mobile.Json.*;
import static com.turkerozturk.dtt.mobile.Screen.*;

final class Entries {
    private static final int PICK_FILE = 51;
    private static final String[] STATES = {"Açık", "Tamamlandı", "Uyarı"};
    private final MainActivity a;
    private String fileProfile, fileTopic, fileDay;

    Entries(MainActivity activity, Bundle saved) {
        a = activity;
        if (saved != null) {
            fileProfile = saved.getString("profile");
            fileTopic = saved.getString("topic");
            fileDay = saved.getString("date");
        }
    }

    void saveState(Bundle state) {
        state.putString("profile", fileProfile);
        state.putString("topic", fileTopic);
        state.putString("date", fileDay);
    }

    void row(String date, String id, JSONObject slot, JSONObject value) {
        LinearLayout card = a.card(a.content);
        String name = a.catalog.name(id);
        LinearLayout top = a.row();
        TextView title = a.text(name, 17, INK, true);
        a.grow(top, title);
        boolean done = value.optInt("status") == 1;
        Button quick = a.button(done ? "✓ Bitti" : "✓ Bitir", done ? GREEN : LIGHT, done ? PAPER : GREEN, () -> {
            try {
                a.journal.edit(date, id, Journal.version(slot), obj("kind", "SET", "status", done ? 0 : 1));
                a.changed();
            } catch (IllegalStateException stale) { a.toast(stale.getMessage()); }
        });
        top.addView(quick);
        card.addView(top);
        String extra = slot.has("conflict") ? " · Karar gerekli" : Journal.count(slot) > 0 ? " · Bekliyor" : "";
        if (value.optInt("attachments") > 0) extra += " · " + value.optInt("attachments") + " ek";
        a.info(card, Times.hms(value.optLong("seconds")) + "  ·  " + STATES[value.optInt("status")] + extra);
        if (!value.optString("note").isEmpty()) a.info(card, value.optString("note")).setMaxLines(3);
        LinearLayout actions = a.row();
        a.grow(actions, a.soft("Düzenle", () -> edit(id, date)));
        a.gap(actions, 5);
        a.grow(actions, a.primary("＋ Süre", () -> oneTopic(id, name)));
        a.gap(actions, 5);
        a.grow(actions, a.soft("＋ Dosya", () -> attach(date, id)));
        card.addView(actions);
    }

    private void oneTopic(String id, String name) {
        Journal j = a.journal;
        long end = System.currentTimeMillis();
        long start = Journal.idleStart(j.clock().optLong("since"), end, j.zone());
        long amount = (end - start) / 1000;
        if (amount <= 0) { a.toast("Henüz bir saniye geçmedi."); return; }
        a.confirm(name + " kaydına " + Times.hms(amount) + " eklensin mi?", () -> {
            try {
                LinkedHashMap<String, Long> share = new LinkedHashMap<>();
                share.put(id, amount);
                j.credit(start, end, share);
                IdleAlarm.reschedule(a);
                a.changed();
            } catch (IllegalStateException stale) { a.toast(stale.getMessage()); }
        });
    }

    private void edit(String id, String date) {
        Journal j = a.journal;
        JSONObject slot = j.day(date).optJSONObject(id);
        JSONObject value = Journal.view(slot);
        JSONObject before = value == null ? obj() : value;
        LinearLayout body = a.inset(18);
        a.info(body, date + "  ·  " + (a.catalog.topics.containsKey(id) ? a.catalog.topics.get(id).path : "#" + id));
        Spinner status = new Spinner(a);
        status.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, STATES));
        status.setSelection(before.optInt("status"));
        body.addView(status, -1, a.dp(50));
        EditText note = a.input(body, "Kayıt notu", before.optString("note"), true);
        EditText duration = a.input(body, "Toplam süre · ss:dd:sn veya dakika", Times.hms(before.optLong("seconds")), false);
        duration.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        a.info(body, "Yalnızca işaretlemek için süreyi sıfır bırakabilirsin. Elle süre düzeltmek saat aralıklarını değiştirmez.");
        CheckBox file = a.check(body, "Kaydettikten sonra dosya seç", false);
        Button delete = a.button("Kaydı sil", 0xffffece9, RED, () -> {});
        if (value != null) body.addView(delete, -1, -2);
        AlertDialog form = a.dialog(a.catalog.name(id), body, "Kaydet", dialog -> {
            String text = note.getText().toString();
            if (text.length() > 65536) throw new IllegalArgumentException("Not en fazla 65.536 karakter olabilir.");
            long seconds = Times.duration(duration.getText().toString());
            JSONObject update = obj("kind", "SET");
            if (!text.equals(before.optString("note"))) set(update, "note", text);
            if (seconds != before.optLong("seconds")) set(update, "seconds", seconds);
            if (status.getSelectedItemPosition() != before.optInt("status")) set(update, "status", status.getSelectedItemPosition());
            if (update.length() > 1 || value == null) j.edit(date, id, Journal.version(slot), update);
            dialog.dismiss();
            a.changed();
            if (file.isChecked()) attach(date, id);
        });
        delete.setOnClickListener(v -> a.confirm(date + " kaydı ve ekleri silinecek. Bu işlem eşitlenince sunucuya da uygulanır.", () -> {
            try {
                j.edit(date, id, Journal.version(slot), obj("kind", "DELETE"));
                form.dismiss();
                a.changed();
            } catch (IllegalStateException stale) { a.toast(stale.getMessage()); }
        }));
    }

    void topics() {
        LinearLayout details = a.card(a.content);
        Catalog c = a.catalog;
        a.title(details, c.topics.size() + " konu");
        a.info(details, c.categories.size() + " kategori  ·  " + c.groups.size() + " grup\n" + Times.stamp(c.updated));
        a.pair(details, a.primary("Listeleri yenile", () -> a.sync(true, true)), a.soft("Kategoriler", () -> {
            LinearLayout panel = a.inset(18);
            a.title(panel, "Gruplar");
            a.info(panel, String.join("\n", c.groups.values()));
            a.title(panel, "Grup / Kategori");
            a.info(panel, String.join("\n", c.categories.values()));
            a.dialog("Yerel katalog", panel, null, null);
        }));
        list(a.content, null, null);
    }

    void pick() {
        if (a.catalog.topics.isEmpty()) { a.show(MainActivity.TOPICS); return; }
        LinearLayout body = a.inset(16);
        AlertDialog dialog = a.dialog("Bugün için konu seç", body, null, null);
        list(body, dialog, null);
    }

    private void list(LinearLayout parent, AlertDialog dialog, LinkedHashSet<String> selected) {
        EditText filter = a.input(parent, "Konu, kategori, grup veya #numara ara", "", false);
        TextView stats = a.info(parent, "");
        LinearLayout rows = a.column();
        parent.addView(rows);
        List<Catalog.Topic> matching = new ArrayList<>();
        class Page {
            int shown;
            void refresh(String query) {
                String[] terms = Catalog.fold(query.trim()).split("\\s+");
                matching.clear();
                for (Catalog.Topic t : a.catalog.topics.values()) if (Catalog.matches(t.key, terms)) matching.add(t);
                shown = 0;
                rows.removeAllViews();
                more();
            }
            void more() {
                int stop = Math.min(matching.size(), shown + 36);
                for (; shown < stop; shown++) {
                    Catalog.Topic t = matching.get(shown);
                    LinearLayout line = a.row();
                    line.setBackground(a.shape(PAPER, 12));
                    line.setPadding(a.dp(12), a.dp(8), a.dp(8), a.dp(8));
                    LinearLayout label = a.column();
                    label.addView(a.text(t.title, 16, INK, true));
                    label.addView(a.text(t.path + "  ·  #" + t.id, 12, SUB, false));
                    a.grow(line, label);
                    if (selected == null) {
                        Button add = a.soft("＋", () -> {
                            if (dialog != null) dialog.dismiss();
                            edit(t.id, a.journal.today());
                        });
                        add.setContentDescription(t.title + " için kayıt");
                        line.addView(add, a.dp(48), -2);
                        line.setOnClickListener(v -> add.performClick());
                    } else {
                        CheckBox pick = a.check(line, "", selected.contains(t.id));
                        pick.setContentDescription(t.title);
                        pick.setOnCheckedChangeListener((v, on) -> {
                            if (on) selected.add(t.id); else selected.remove(t.id);
                            stats();
                        });
                        line.setOnClickListener(v -> pick.toggle());
                    }
                    rows.addView(line);
                    a.gap(rows, 6);
                }
                if (shown < matching.size()) {
                    Button more = a.soft("Devamını göster", () -> {});
                    more.setOnClickListener(v -> { rows.removeView(v); more(); });
                    rows.addView(more);
                }
                stats();
            }
            void stats() {
                String found = a.getString(R.string.found, matching.size());
                stats.setText(selected == null ? found : a.getString(R.string.selected, found, selected.size()));
            }
        }
        Page page = new Page();
        a.watch(filter, page::refresh);
        page.refresh("");
    }

    void split() {
        if (a.catalog.topics.isEmpty()) { a.show(MainActivity.TOPICS); return; }
        Journal journal = a.journal;
        long end = System.currentTimeMillis();
        long since = Journal.idleStart(journal.clock().optLong("since"), end, journal.zone());
        long total = (end - since) / 1000;
        if (total <= 0) { a.toast("Henüz bir saniye geçmedi."); return; }
        LinkedHashSet<String> picked = new LinkedHashSet<>();
        LinearLayout body = a.inset(16);
        a.info(body, "Bir veya daha fazla konu seç. Sıralama seçim sırasıdır.");
        AlertDialog dialog = a.dialog(Times.hms(total) + "  ·  Süre ekle", body, "Paylaştır", d -> {
            if (picked.isEmpty() || picked.size() > Math.min(total, 30)) {
                throw new IllegalArgumentException("En az bir, en fazla " + Math.min(total, 30) + " konu seç.");
            }
            shares(d, journal, picked, since, end, total);
        });
        list(body, dialog, picked);
    }

    private void shares(AlertDialog picker, Journal journal, LinkedHashSet<String> selected, long start, long end, long total) {
        LinearLayout body = a.inset(18);
        a.info(body, "Süreler seçim sırasıyla arka arkaya kaydedilir. Dağıtmadığın süre ve bu ekranda geçen zaman sayaçta kalır.");
        LinkedHashMap<String, EditText> fields = new LinkedHashMap<>();
        for (String id : selected) {
            long amount = Journal.share(total, selected.size(), fields.size());
            EditText input = a.input(body, a.catalog.name(id) + "  ·  ss:dd:sn veya dakika", Times.hms(amount), false);
            input.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
            fields.put(id, input);
        }
        TextView balance = a.info(body, "");
        Runnable refresh = () -> {
            long left = total;
            try {
                for (EditText input : fields.values()) left -= Times.duration(input.getText().toString());
                balance.setText(a.getString(left < 0 ? R.string.excess : R.string.remaining, Times.hms(Math.abs(left))));
                balance.setTextColor(left < 0 ? RED : GREEN);
            } catch (IllegalArgumentException e) { balance.setText(e.getMessage()); }
        };
        for (EditText input : fields.values()) a.watch(input, value -> refresh.run());
        refresh.run();
        body.addView(a.soft("Eşit böl", () -> {
            int index = 0;
            for (EditText input : fields.values()) input.setText(Times.hms(Journal.share(total, fields.size(), index++)));
        }));
        a.dialog("Toplam  " + Times.hms(total), body, "Süreyi ekle", d -> {
            LinkedHashMap<String, Long> shares = new LinkedHashMap<>();
            for (String id : selected) shares.put(id, Times.duration(fields.get(id).getText().toString()));
            journal.credit(start, end, shares);
            d.dismiss();
            picker.dismiss();
            IdleAlarm.reschedule(a);
            a.changed();
        });
    }

    private void attach(String date, String topic) {
        fileProfile = a.journal.profile;
        fileDay = date;
        fileTopic = topic;
        a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true), PICK_FILE);
    }

    void fileResult(int code, int result, Intent data) {
        if (code != PICK_FILE || result != android.app.Activity.RESULT_OK || data == null
                || data.getData() == null || fileProfile == null) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) return;
        Journal target = new Journal(a.vault, fileProfile);
        String date = fileDay, topic = fileTopic;
        a.toast("Dosya telefona kopyalanıyor…");
        Sync.worker.execute(() -> {
            try {
                String name = "dosya.bin";
                try (Cursor cursor = a.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && !cursor.isNull(0)) name = cursor.getString(0);
                }
                int limit = Math.min(8, target.config().optInt("limit", 8));
                try (InputStream input = a.getContentResolver().openInputStream(uri)) {
                    if (input == null || name.isEmpty() || name.length() > 255) throw new IllegalArgumentException();
                    byte[] bytes = MobileApi.read(input, limit * 1024 * 1024);
                    if (bytes.length == 0) throw new IllegalArgumentException();
                    target.attach(date, topic, name, bytes);
                }
                if (target.config().optBoolean("auto")) SyncJob.schedule(a);
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed() && target.profile.equals(a.journal.profile)) {
                        a.toast("Dosya kaydedildi.");
                        a.changed();
                    }
                });
            } catch (Exception failure) {
                a.runOnUiThread(() -> a.toast("Dosya eklenemedi. Dosya adını, içeriğini ve boyut sınırını kontrol et."));
            }
        });
    }

    void pending() {
        LinearLayout header = a.card(a.content);
        a.title(header, "Telefondaki işlemler");
        a.info(header, "Eski günler de orijinal tarihleriyle aktarılır. Başarıyla aktarılan eklerin telefon kopyası kaldırılır.");
        a.info(header, a.vault.get("sync/" + a.journal.profile).optString("message"));
        header.addView(a.primary("Şimdi eşitle", () -> a.sync(false, true)));
        List<Journal.Pending> items = a.journal.pending();
        if (items.isEmpty()) a.info(a.content, "Bekleyen işlem yok.");
        for (Journal.Pending item : items) {
            LinearLayout card = a.card(a.content);
            a.title(card, a.catalog.name(item.topic));
            a.info(card, item.date + "  ·  " + Journal.count(item.slot) + " işlem");
            a.info(card, "Telefon  ·  " + describe(Journal.view(item.slot))).setTextIsSelectable(true);
            for (int i = 0; i < Journal.count(item.slot); i++) {
                JSONObject edit = item.slot.optJSONArray("queue").optJSONObject(i);
                if (edit.has("filename")) a.info(card, "Ek  ·  " + edit.optString("filename"));
            }
            JSONObject remote = item.slot.optJSONObject("conflict");
            if (item.slot.has("rejected")) {
                a.info(card, item.slot.optString("rejected")).setTextColor(RED);
                card.addView(a.soft("Yerel işlemleri iptal et", () -> a.confirm(
                        "Bu kayda ait gönderilmemiş değişiklikler ve ekler silinsin mi?", () -> {
                    try {
                        a.journal.cancelRejected(item);
                        a.show(MainActivity.QUEUE);
                    } catch (IllegalStateException stale) { a.toast(stale.getMessage()); }
                })));
            } else if (remote != null) {
                a.info(card, "Sunucu değişti  ·  " + describe(remote.optLong("id") == 0 ? null : remote)).setTextIsSelectable(true);
                a.pair(card, a.soft("Sunucuyu al", () -> resolve(item, false)),
                        a.primary("Telefonu uygula", () -> resolve(item, true)));
            }
        }
    }

    private String describe(JSONObject value) {
        return value == null ? "Kayıt yok" : STATES[value.optInt("status")] + " · " + Times.hms(value.optLong("seconds"))
                + " · " + value.optInt("attachments") + " ek\n" + value.optString("note");
    }

    private void resolve(Journal.Pending item, boolean local) {
        a.confirm(local ? "Bekleyen adımlar sunucudaki son kayda uygulanacak. Bunlar değişen alanların üzerine yazabilir veya kaydı silebilir. Devam edilsin mi?"
                : "Bu kayıt için telefondaki bekleyen değişiklikler ve gönderilmemiş ekler silinsin mi?", () -> {
            try {
                a.journal.resolve(item, local);
                a.show(MainActivity.QUEUE);
                if (local) a.sync(false, true);
            } catch (IllegalStateException failure) { a.toast(failure.getMessage()); }
        });
    }
}
