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
        LinearLayout language = a.card(a.content);
        a.title(language, a.getString(R.string.language));
        boolean tr = AppLanguage.turkish(a);
        Button english = a.button(a.getString(R.string.english), tr ? LIGHT : GREEN, tr ? GREEN : PAPER,
                () -> AppLanguage.choose(a, false));
        Button turkish = a.button(a.getString(R.string.turkish), tr ? GREEN : LIGHT, tr ? PAPER : GREEN,
                () -> AppLanguage.choose(a, true));
        english.setSelected(!tr);
        turkish.setSelected(tr);
        a.pair(language, english, turkish);
        a.info(language, a.getString(R.string.language_hint));
        var start = a.check(language, a.getString(R.string.r_home), a.homePage() == MainActivity.FAVORITES);
        start.setOnCheckedChangeListener((view, on) ->
                a.getSharedPreferences("display",0).edit().putBoolean("startFavorites",on).apply());
        language.addView(a.soft(a.getString(R.string.tiles_settings), () -> ChoiceTiles.settings(a)),-1,-2);
        LinearLayout servers = a.card(a.content);
        a.title(servers, a.getString(R.string.servers));
        if (!a.paired()) {
            a.info(servers, a.getString(R.string.first_sync));
        }
        for (String key : a.vault.keys("server/")) {
            String id = key.substring(7);
            JSONObject server = a.vault.get(key);
            boolean active = id.equals(a.journal.profile);
            Journal profile = new Journal(a.vault, id);
            int pending = profile.pendingCount() + new TimerBook(profile).waiting();
            a.gap(servers, 12);
            servers.addView(a.text((active ? "✓  " : "") + server.optString("name"), 17, GREEN, true));
            a.info(servers, server.optString("url") + "\n" + server.optString("zone") + "  ·  "
                    + (server.optBoolean("auto") ? a.getString(R.string.auto_sync) : a.getString(R.string.manual_sync))
                    + "  ·  " + a.getString(R.string.pending_count, pending));
            a.pair(servers, a.soft(active ? a.getString(R.string.test) : a.getString(R.string.select), () -> {
                if (active) test(server, a::toast);
                else {
                    a.vault.put("active", obj("profile", id));
                    a.bind();
                    a.show(a.homePage());
                    if (server.optBoolean("auto")) a.sync(false, false);
                }
            }), a.soft(a.getString(R.string.edit), () -> form(id, server)));
        }
        a.gap(servers, 14);
        servers.addView(a.primary(a.getString(R.string.add_server), () -> form(UUID.randomUUID().toString(), obj())), -1, -2);
        if (a.paired()) servers.addView(a.soft(a.getString(R.string.pending_changes), () -> a.show(MainActivity.QUEUE)));
        LinearLayout panel = a.card(a.content);
        a.title(panel, a.getString(R.string.idle_title));
        JSONObject prefs = a.vault.get("alarm");
        a.info(panel, (prefs.optBoolean("on") ? a.getString(R.string.idle_period, prefs.optInt("minutes", 15)) : a.getString(R.string.off))
                + " · " + (IdleAlarm.precise(a) ? a.getString(R.string.exact) : a.getString(R.string.inexact)));
        a.pair(panel, a.primary(a.getString(R.string.alarm_settings), this::alarm),
                a.soft(a.getString(R.string.alarm_sound), this::soundSettings));
        VisitSettings.render(a);
        SamsungSteps.settings(a);
        LinearLayout messages = a.card(a.content);
        a.title(messages,a.getString(R.string.comm_options));
        a.communications.options(messages, () -> {});
        LinearLayout sharing = a.card(a.content);
        a.title(sharing,a.getString(R.string.share_title));
        a.chatFiles.setting(sharing);
        a.shares.setting(sharing);
        a.info(messages,a.getString(R.string.comm_privacy));
        LinearLayout privacy = a.card(a.content);
        a.title(privacy, a.getString(R.string.security));
        CheckBox capture = a.check(privacy, a.getString(R.string.screenshots), a.allowScreenshots());
        capture.setOnCheckedChangeListener((v, checked) -> {
            a.getSharedPreferences("display", 0).edit().putBoolean("allowScreenshots", checked).apply();
            a.capturePolicy(a.getWindow());
        });
        a.info(privacy, a.getString(R.string.screenshots_hint));
        a.info(privacy, !a.paired() ? a.getString(R.string.no_profile) : (a.journal.config().optBoolean("http")
                ? a.getString(R.string.http_status) : a.getString(R.string.https_status)));
        privacy.addView(a.soft(a.getString(R.string.security_status), this::security));
    }

    private void form(String id, JSONObject old) {
        boolean existing = old.has("database");
        LinearLayout panel = a.inset(16);
        EditText name = a.input(panel, a.getString(R.string.profile_name), old.optString("name"), false);
        EditText url = a.input(panel, a.getString(R.string.server_address), old.optString("url"), false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setHint("http://192.168.1.20:8081");
        EditText key = a.input(panel, existing ? a.getString(R.string.new_key) : a.getString(R.string.key_name), "", false);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        CheckBox local = a.check(panel, a.getString(R.string.local_http), old.optBoolean("http"));
        a.info(panel, a.getString(R.string.http_warning))
                .setTextColor(RED);
        CheckBox auto = a.check(panel, a.getString(R.string.auto_checkbox), old.optBoolean("auto"));
        a.info(panel, a.getString(R.string.auto_warning));
        TextView state = a.info(panel, a.getString(R.string.verify_hint));
        java.util.function.Supplier<JSONObject> config = () -> {
            String address = Endpoint.normalize(url.getText().toString(), local.isChecked());
            String token = key.getText().toString().trim();
            if (token.isEmpty()) {
                if (!address.equals(old.optString("url"))) {
                    throw new IllegalArgumentException(a.getString(R.string.new_address_key));
                }
                token = old.optString("token");
            }
            String label = name.getText().toString().trim();
            return obj("name", label.isEmpty() ? address : label, "url", address, "http", address.startsWith("http:"),
                    "token", token, "database", old.optString("database"), "auto", auto.isChecked());
        };
        panel.addView(a.soft(a.getString(R.string.test_connection), () -> {
            try {
                JSONObject values = config.get();
                state.setText(R.string.connecting);
                test(values, state::setText);
            } catch (IllegalArgumentException invalid) { state.setText(a.message(invalid)); }
        }));
        Button remove = a.button(a.getString(R.string.delete_profile), PAPER, RED, () -> {});
        if (existing) panel.addView(remove);
        AlertDialog dialog = a.dialog(existing ? a.getString(R.string.edit_profile) : a.getString(R.string.new_connection), panel, a.getString(R.string.save_fetch), d -> {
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
                        a.show(a.homePage());
                        a.sync(true, true);
                    });
                } catch (Exception failure) {
                    a.runOnUiThread(() -> {
                        state.setText(SyncStatus.describe(a, SyncStatus.failure(failure)));
                        d.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        d.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(true);
                        d.setCancelable(true);
                        remove.setEnabled(true);
                    });
                }
            });
        });
        remove.setOnClickListener(v -> a.confirm(a.getString(R.string.delete_profile_question), () -> {
            Journal j = new Journal(a.vault, id);
            if (new Captures(j).any()) { a.toast(a.getString(R.string.cap_block)); return; }
            if (j.pendingCount() > 0 || new TimerBook(j).waiting() > 0) { a.toast(a.getString(R.string.sync_first)); return; }
            remove.setEnabled(false);
            dialog.setCancelable(false);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
            Sync.worker.execute(() -> {
                a.vault.atomic(() -> {
                    if (j.pendingCount() > 0 || new TimerBook(j).waiting() > 0) return;
                    new CatalogCache(a.vault, id).clear();
                    Favorites.storage(a.vault, id).clear();
                    Routines.clear(j);
                    for (String prefix : new String[]{"server/", "clock/", "sync/", "drafts/", "aliases/", "health/", "measurements/", "handoff/", "watches/", "last-clock/", "picker/", "food-plan/", "geo/", "visits/"}) a.vault.put(prefix + id, null);
                    for (String row : a.vault.keys("phone-seen/" + id + "/")) a.vault.put(row, null);
                    for (String row : a.vault.keys("day/" + id + "/")) a.vault.put(row, null);
                    if (Journal.active(a.vault).equals(id)) {
                        var remaining = a.vault.keys("server/");
                        a.vault.put("active", remaining.isEmpty() ? null : obj("profile", remaining.get(0).substring(7)));
                    }
                });
                a.runOnUiThread(() -> {
                    if (!a.isDestroyed()) {
                        dialog.dismiss();
                        if (j.pendingCount() > 0 || new TimerBook(j).waiting() > 0) a.toast(a.getString(R.string.sync_first));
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
                a.runOnUiThread(() -> result.accept(a.getString(R.string.test_ok, info.optString("today"), info.optString("zone"))));
            } catch (Exception failure) { a.runOnUiThread(() -> result.accept(SyncStatus.describe(a, SyncStatus.failure(failure)))); }
        });
    }

    private void alarm() {
        JSONObject old = a.vault.get("alarm");
        LinearLayout panel = a.inset(18);
        CheckBox enabled = a.check(panel, a.getString(R.string.alarm_enabled), old.optBoolean("on"));
        EditText minutes = a.input(panel, a.getString(R.string.alarm_period), old.optString("minutes", "15"), false);
        minutes.setInputType(InputType.TYPE_CLASS_NUMBER);
        a.info(panel, a.getString(R.string.alarm_tip));
        if (Build.VERSION.SDK_INT >= 31 && !IdleAlarm.precise(a)) {
            panel.addView(a.soft(a.getString(R.string.alarm_exact), () -> open(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + a.getPackageName())))));
        }
        a.dialog(a.getString(R.string.alarm), panel, a.getString(R.string.save), d -> {
            String input = minutes.getText().toString();
            if (!input.matches("[0-9]{1,4}") || Integer.parseInt(input) < 1 || Integer.parseInt(input) > 1440) {
                throw new IllegalArgumentException(a.getString(R.string.alarm_range));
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
        catch (android.content.ActivityNotFoundException e) { a.toast(a.getString(R.string.permission_settings)); }
    }

    private void soundSettings() {
        open(new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, a.getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, IdleAlarm.CHANNEL));
    }

    private void security() {
        LinearLayout panel = a.inset(16);
        a.title(panel, a.getString(R.string.device));
        a.info(panel, a.getString(R.string.device_protection));
        a.info(panel, a.getString(a.allowScreenshots() ? R.string.capture_on : R.string.capture_off))
                .setTextColor(a.allowScreenshots() ? RED : GREEN);
        a.info(panel, a.getString(R.string.backup_status));
        a.title(panel, a.getString(R.string.connection));
        for (String key : a.vault.keys("server/")) {
            JSONObject s = a.vault.get(key);
            a.info(panel, s.optString("name") + " · " + (s.optBoolean("http") ? a.getString(R.string.http_short) : a.getString(R.string.https_short))
                    + " · " + a.getString(s.optBoolean("auto") ? R.string.auto_sync : R.string.manual_sync)).setTextColor(s.optBoolean("http") ? RED : GREEN);
        }
        a.info(panel, a.getString(R.string.web_privacy));
        a.info(panel, a.getString(R.string.lock_tip));
        a.dialog(a.getString(R.string.security_status), panel, null, null);
    }
}
