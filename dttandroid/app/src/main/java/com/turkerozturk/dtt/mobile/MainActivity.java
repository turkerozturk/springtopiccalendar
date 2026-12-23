package com.turkerozturk.dtt.mobile;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import org.json.JSONObject;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static com.turkerozturk.dtt.mobile.Json.*;

public final class MainActivity extends Screen {
    static final int TODAY = 0, TOPICS = 1, NOTE = 2, WEB = 3, SETTINGS = 4, QUEUE = 5;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final String[] tabs = {"Bugün", "Konular", "Not", "Web", "Ayarlar"};
    private int tab;
    private boolean resumed, syncing;
    private EditText scratch;
    private Button counter;
    private TextView summary;
    private long since, generation;
    private String shownDay;
    Journal journal;
    Catalog catalog;
    Entries editor;
    private PreferencesPage settings;
    LinearLayout content;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        IdleAlarm.channel(this);
        editor = new Entries(this, state);
        settings = new PreferencesPage(this);
        try {
            bind();
        } catch (IllegalStateException locked) {
            root.addView(text("Şifreli kayıtlar açılamadı. Uygulama verilerini silmeden cihaz kilidini kontrol et.", 18, PAPER, true));
            return;
        }
        tab = state == null ? (paired() ? TODAY : SETTINGS) : state.getInt("tab");
        show(tab);
        handle(getIntent());
    }

    void bind() {
        journal = new Journal(vault, Journal.active(vault));
        catalog = new Catalog(journal.catalog());
        IdleAlarm.reschedule(this);
    }

    boolean paired() { return journal != null && !journal.profile.isEmpty(); }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    private void handle(Intent intent) {
        if (IdleAlarm.OPEN.equals(intent.getAction()) && paired()) {
            intent.setAction(null);
            show(TODAY);
            editor.split();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        editor.saveState(out);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        editor.fileResult(code, result, data);
    }

    @Override protected void onResume() {
        super.onResume();
        if (journal == null) return;
        resumed = true;
        if (!journal.profile.equals(Journal.active(vault))) bind();
        if (paired()) IdleAlarm.reschedule(this);
        if (tab == TODAY || tab == SETTINGS || tab == QUEUE) show(tab);
        handler.post(tick);
        if (paired() && journal.config().optBoolean("auto")) sync(false, false);
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 77) {
            IdleAlarm.reschedule(this);
            if (results.length == 0 || results[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                toast("Bildirim izni olmadan hatırlatma gösterilemez.");
            }
        }
    }

    @Override protected void onPause() {
        resumed = false;
        handler.removeCallbacks(tick);
        saveScratch();
        super.onPause();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (paired() && tab == TODAY) {
                if (!shownDay.equals(LocalDate.now(activeZone).toString()) || generation != Sync.generation) show(TODAY);
                if (counter != null) counter.setText(getString(R.string.add_time,
                        Times.hms(Math.max(0, System.currentTimeMillis() - since) / 1000)));
            }
            handler.postDelayed(this, 1000);
        }
    };
    private java.time.ZoneId activeZone;

    void show(int page) {
        if (page == WEB) {
            if (!paired()) toast("Önce bir sunucu ekle.");
            else startActivity(new Intent(this, BrowserActivity.class));
            return;
        }
        saveScratch();
        scratch = null;
        counter = null;
        summary = null;
        tab = page;
        root.removeAllViews();
        LinearLayout bar = row();
        bar.setPadding(dp(15), dp(6), dp(10), dp(6));
        LinearLayout labels = column();
        labels.addView(text("DTT   /   " + (page == QUEUE ? "Bekleyenler" : tabs[page]), 19, PAPER, true));
        String name = paired() ? journal.config().optString("name") : "Sunucu seçilmedi";
        summary = text(name, 13, LIGHT, false);
        summary.setSingleLine();
        labels.addView(summary);
        grow(bar, labels);
        if (paired()) bar.addView(button(syncing ? "Eşitleniyor…" : "↻  Eşitle", DEEP, PAPER, () -> sync(false, true)));
        root.addView(bar);
        content = inset(14);
        int width = getResources().getConfiguration().screenWidthDp;
        int side = Math.max(14, (width - 680) / 2);
        content.setPadding(dp(side), dp(14), dp(side), dp(18));
        ScrollView scroll = scroll(content);
        scroll.setBackgroundColor(CANVAS);
        grow(root, scroll);
        LinearLayout nav = row();
        nav.setPadding(dp(4), dp(5), dp(4), dp(5));
        for (int i = 0; i < tabs.length; i++) {
            int target = i;
            Button b = button(tabs[i], i == page ? LIGHT : DEEP, i == page ? DEEP : PAPER, () -> show(target));
            b.setTextSize(13);
            b.setPadding(0, dp(4), 0, dp(4));
            grow(nav, b);
        }
        root.addView(nav);
        if (page == NOTE) notes();
        else if (page == SETTINGS || !paired()) settings.render();
        else if (page == QUEUE) editor.pending();
        else if (page == TOPICS) editor.topics();
        else today();
    }

    private void today() {
        generation = Sync.generation;
        activeZone = journal.zone();
        shownDay = LocalDate.now(activeZone).toString();
        JSONObject day = journal.day(shownDay);
        JSONObject clock = journal.clock();
        long now = System.currentTimeMillis();
        since = Journal.idleStart(clock.optLong("since"), now, activeZone);
        int done = 0, total = 0;
        long seconds = 0;
        for (String id : Journal.keys(day)) {
            JSONObject value = Journal.view(day.optJSONObject(id));
            if (value == null) continue;
            seconds += value.optLong("seconds");
            if (value.optInt("status") == 1) done++;
            total++;
        }
        LinearLayout hero = card(content);
        hero.setBackground(shape(DEEP, 18));
        String date = LocalDate.parse(shownDay).format(DateTimeFormatter.ofPattern("d MMMM, EEEE", Locale.forLanguageTag("tr")));
        hero.addView(text(date, 15, LIGHT, false));
        gap(hero, 5);
        TextView elapsed = text(Times.hms(seconds), 32, PAPER, true);
        elapsed.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hero.addView(elapsed);
        hero.addView(text(total + " kayıt   ·   " + done + " tamamlandı   ·   kayıt süresi", 14, LIGHT, false));
        gap(hero, 14);
        counter = button(getString(R.string.add_time, Times.hms((now - since) / 1000)), AMBER, INK, editor::split);
        hero.addView(counter, -1, -2);
        boolean muted = clock.optBoolean("muted");
        pair(hero, button(muted ? "Sesi aç" : "Turu sustur", DEEP, LIGHT, () -> {
            IdleAlarm.mute(this, !muted);
            show(TODAY);
        }), button("Sayacı sıfırla", DEEP, LIGHT, () -> confirm("Yalnızca henüz atanmamış süre sıfırlansın mı?", () -> {
            vault.put("clock/" + journal.profile, obj("since", System.currentTimeMillis()));
            IdleAlarm.reschedule(this);
            show(TODAY);
        })));
        int pending = journal.pending().size();
        pair(content, primary("＋ Kayıt", editor::pick),
                soft(pending + " bekleyen", () -> show(QUEUE)));
        JSONObject status = vault.get("sync/" + journal.profile);
        info(content, Times.stamp(status.optLong("at")) + "  ·  " + status.optString("message", "Yerel kayıt"));
        if (catalog.topics.isEmpty()) {
            content.addView(soft("Konuları al", () -> sync(true, true)));
        } else if (total == 0) {
            info(content, "Bugün henüz kayıt yok. Süreyi dağıtabilir veya bir konuyu doğrudan tamamlandı işaretleyebilirsin.");
        }
        gap(content, 6);
        for (String id : Journal.keys(day)) {
            JSONObject slot = day.optJSONObject(id);
            JSONObject value = Journal.view(slot);
            if (value != null) editor.row(shownDay, id, slot, value);
        }
    }

    private final Runnable save = this::saveScratch;
    private void saveScratch() {
        handler.removeCallbacks(save);
        if (scratch != null) vault.put("scratch", obj("text", scratch.getText().toString()));
    }

    private void notes() {
        LinearLayout panel = card(content);
        title(panel, "Hızlı not");
        info(panel, "Yalnızca bu cihazda. Profil değiştirince de burada kalır. Otomatik kaydedilir.");
        scratch = input(panel, "Serbest metin", vault.get("scratch").optString("text"), true);
        scratch.setMinLines(12);
        scratch.setGravity(Gravity.START | Gravity.TOP);
        watch(scratch, v -> { handler.removeCallbacks(save); handler.postDelayed(save, 350); });
        pair(panel, primary("Kaydet", () -> { saveScratch(); toast("Telefona kaydedildi."); }),
                soft("Temizle", () -> confirm("Yerel not silinsin mi?", () -> {
                    scratch.setText("");
                    saveScratch();
                })));
    }

    void changed() {
        boolean auto = journal.config().optBoolean("auto");
        if (auto) SyncJob.schedule(this);
        show(TODAY);
        if (auto) sync(false, false);
    }

    void sync(boolean full, boolean manual) {
        if (syncing || !paired()) {
            if (manual) toast("Eşitleme devam ediyor.");
            return;
        }
        Journal target = journal;
        syncing = true;
        if (summary != null) summary.setText(R.string.syncing);
        Sync.worker.execute(() -> {
            String message;
            try {
                message = Sync.run(target, full, () -> false);
            } catch (Exception failure) {
                message = MobileApi.explain(failure);
                vault.put("sync/" + target.profile, obj("message", message));
                if (target.config().optBoolean("auto") && !target.pending().isEmpty()) SyncJob.schedule(this);
            }
            String result = message;
            runOnUiThread(() -> {
                syncing = false;
                if (isDestroyed() || isFinishing() || target != journal) return;
                catalog = new Catalog(target.catalog());
                if (manual && resumed) toast(result);
                if (tab == TODAY || tab == QUEUE || (tab == TOPICS && manual) || tab == SETTINGS) show(tab);
                else if (summary != null) summary.setText(target.config().optString("name"));
            });
        });
    }

    @Override public void onBackPressed() {
        if (tab != TODAY && paired()) show(TODAY);
        else finish();
    }
}
