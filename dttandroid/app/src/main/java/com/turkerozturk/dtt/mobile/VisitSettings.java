package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import org.json.JSONObject;
import java.util.LinkedHashMap;
import static com.turkerozturk.dtt.mobile.Json.*;

final class VisitSettings {
    static final int REQUEST = 793;
    private VisitSettings() {}

    static void render(MainActivity a) {
        if (!a.paired()) return;
        JSONObject p = Visits.settings(a.journal);
        LinearLayout panel = a.card(a.content);
        a.title(panel, a.getString(R.string.geo_title));
        boolean permitted = VisitService.permission(a);
        var status = a.info(panel, a.getString(R.string.off));
        if (p.optBoolean("on")) status.post(new Runnable() {
            @Override public void run() {
                if (!status.isAttachedToWindow() || !a.paired()) return;
                if (!Visits.settings(a.journal).optBoolean("on")) { status.setText(R.string.off); return; }
                if (!VisitService.permission(a)) status.setText(R.string.geo_permission);
                else if (!VisitService.available(a, p.optBoolean("battery"))) status.setText(R.string.geo_location);
                else status.setText(VisitService.diagnostic(a));
                status.postDelayed(this, 3000);
            }
        });
        a.info(panel, a.getString(R.string.geo_hint));
        if (!permitted) panel.addView(a.soft(a.getString(R.string.geo_permission), () ->
                a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION}, REQUEST)));
        panel.addView(a.soft(a.getString(R.string.geo_location),
                () -> a.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))));
        if (a.catalog.places == null || a.catalog.places.length() == 0) a.info(panel, a.getString(R.string.geo_empty));
        panel.addView(a.primary(a.getString(R.string.geo_options), () -> options(a)));
        if (p.optBoolean("on")) panel.addView(a.soft(a.getString(R.string.geo_stop), () -> {
            Visits.disable(a.journal);
            VisitService.resume(a, true);
            a.show(MainActivity.SETTINGS);
        }));
    }

    private static EditText number(MainActivity a, LinearLayout parent, int label, int value) {
        EditText input = a.input(parent, a.getString(label), Integer.toString(value), false);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        return input;
    }

    private static int read(EditText input, int min, int max) {
        try {
            int n = Integer.parseInt(input.getText().toString().trim());
            if (n >= min && n <= max) return n;
        } catch (NumberFormatException ignored) {}
        input.setError(min + " – " + max);
        input.requestFocus();
        return -1;
    }

    private static void options(MainActivity a) {
        Journal j = a.journal;
        JSONObject p = Visits.settings(j);
        LinearLayout panel = a.inset(14);
        CheckBox on = a.check(panel, a.getString(R.string.geo_enable), p.optBoolean("on"));
        CheckBox background = a.check(panel, a.getString(R.string.geo_background), p.optBoolean("background"));
        CheckBox battery = a.check(panel, a.getString(R.string.geo_battery), p.optBoolean("battery"));
        EditText interval = number(a, panel, R.string.geo_interval, p.optInt("seconds", 60));
        EditText radius = number(a, panel, R.string.geo_radius, p.optInt("radius", Visits.DEFAULT_RADIUS));
        EditText accuracy = number(a, panel, R.string.geo_accuracy, p.optInt("accuracy", 50));
        a.info(panel, a.getString(R.string.geo_places));
        JSONObject previous = p.optJSONObject("selected"), states = a.vault.get("visits/" + j.profile);
        EditText search = a.input(panel, a.getString(R.string.geo_filter), "", false);
        var boxes = new LinkedHashMap<String, CheckBox>();
        if (a.catalog.places != null) for (String id : Journal.keys(a.catalog.places)) {
            var topic = a.catalog.topics.get(id);
            JSONObject place = a.catalog.places.optJSONObject(id);
            if (topic == null || place == null) continue;
            String label = topic.title + "  ·  #" + id;
            if (place.optInt("radius") > 0) label += "  ·  " + place.optInt("radius") + " m";
            if (states.has(id)) label += "\n" + a.getString(R.string.geo_last) + " " + states.optJSONObject(id).optString("at");
            boxes.put(id, a.check(panel, label, previous != null && previous.optBoolean(id)));
        }
        a.watch(search, text -> boxes.forEach((id, box) ->
                box.setVisibility(Catalog.fold(box.getText().toString()).contains(Catalog.fold(text)) ? View.VISIBLE : View.GONE)));
        a.dialog(a.getString(R.string.geo_title), panel, a.getString(R.string.save), dialog -> {
            if (j != a.journal) { dialog.dismiss(); return; }
            int r = read(radius, 10, 50000), seconds = read(interval, 5, 3600), limit = read(accuracy, 5, 1000);
            if (r < 0 || seconds < 0 || limit < 0) return;
            JSONObject selected = obj();
            boxes.forEach((id, box) -> { if (box.isChecked()) set(selected, id, true); });
            if (on.isChecked() && selected.length() == 0) { a.toast(a.getString(R.string.geo_select)); return; }
            if (on.isChecked() && !VisitService.permission(a)) {
                a.toast(a.getString(R.string.geo_permission));
                return;
            }
            a.vault.atomic(() -> {
                JSONObject active = a.vault.get("visits/" + j.profile);
                for (String id : Journal.keys(active)) if (!on.isChecked() || !selected.has(id)) active.remove(id);
                a.vault.put("visits/" + j.profile, active);
                a.vault.put("geo/" + j.profile, obj("on", on.isChecked(), "selected", selected,
                        "radius", r, "seconds", seconds, "accuracy", limit,
                        "battery", battery.isChecked(), "background", background.isChecked()));
            });
            dialog.dismiss();
            VisitService.resume(a, true);
            a.show(MainActivity.SETTINGS);
            if (on.isChecked() && background.isChecked() && Build.VERSION.SDK_INT >= 33 &&
                    a.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                a.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST);
        });
    }
}
