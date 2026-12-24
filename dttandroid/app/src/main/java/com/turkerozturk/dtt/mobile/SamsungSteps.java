package com.turkerozturk.dtt.mobile;

import android.annotation.TargetApi;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.health.connect.*;
import android.health.connect.datatypes.*;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.OutcomeReceiver;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Read only in the foreground. Individual permissions and per-profile destinations are optional. */
final class SamsungSteps {
    static final int REQUEST = 78;
    static final String READ = "android.permission.health.READ_STEPS";
    private int generation;
    private TextView value;

    enum Metric {
        STEPS("steps", READ, R.string.steps_label),
        ENERGY("kcal", "android.permission.health.READ_ACTIVE_CALORIES_BURNED", R.string.kcal_label),
        EXERCISE("min", "android.permission.health.READ_EXERCISE", R.string.exercise_label);

        final String unit, permission;
        final int label;
        Metric(String unit, String permission, int label) {
            this.unit = unit;
            this.permission = permission;
            this.label = label;
        }

        boolean granted(Context c) { return c.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("display", Context.MODE_PRIVATE); }

    static boolean enabled(Context c) {
        return Build.VERSION.SDK_INT >= 34 && prefs(c).getBoolean("samsungSteps", false);
    }

    static void settings(MainActivity a) {
        LinearLayout panel = a.card(a.content);
        a.title(panel, a.getString(R.string.health_title));
        CheckBox toggle = a.check(panel, a.getString(R.string.health_toggle), enabled(a));
        if (Build.VERSION.SDK_INT < 34) {
            toggle.setEnabled(false);
            a.info(panel, a.getString(R.string.health_missing));
            return;
        }
        a.info(panel, a.getString(R.string.health_tip));
        a.info(panel, a.getString(android.os.ext.SdkExtensions.getExtensionVersion(Build.VERSION_CODES.UPSIDE_DOWN_CAKE) >= 20
                ? R.string.steps_native : R.string.steps_source));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            prefs(a).edit().putBoolean("samsungSteps", checked).apply();
            if (checked && !Metric.STEPS.granted(a)) request(a, Metric.STEPS);
            a.show(MainActivity.SETTINGS);
        });
        if (enabled(a)) {
            a.info(panel, a.getString(R.string.health_details));
            if (a.paired() && a.journal.config().optBoolean("http"))
                a.info(panel, a.getString(R.string.transfer_http)).setTextColor(Screen.RED);
            for (Metric metric : Metric.values()) {
                a.gap(panel, 8);
                a.title(panel, a.getString(metric.label));
                if (!metric.granted(a)) panel.addView(a.soft(a.getString(R.string.health_allow), () -> request(a, metric)));
                else a.info(panel, a.getString(R.string.health_on));
                if (!a.paired()) continue;
                Journal target = a.journal;
                String id = Measurements.mappings(target).optString(metric.unit);
                panel.addView(a.soft(id.isEmpty() ? a.getString(R.string.health_choose) : a.editor.name(id), () ->
                        a.editor.chooseMapping(topic -> {
                            String prompt = a.getString(R.string.health_confirm, a.getString(metric.label),
                                    a.editor.name(topic), target.config().optString("name"));
                            if (target.config().optBoolean("http")) prompt += "\n" + a.getString(R.string.transfer_http);
                            a.confirm(prompt, () -> {
                                if (!Measurements.map(target, metric.unit, topic)) a.toast(a.getString(R.string.health_duplicate));
                                a.show(MainActivity.SETTINGS);
                            });
                        })), -1, -2);
                if (!id.isEmpty()) panel.addView(a.button(a.getString(R.string.health_unlink), Screen.PAPER, Screen.RED, () -> {
                    Measurements.map(target, metric.unit, null);
                    a.show(MainActivity.SETTINGS);
                }));
            }
        } else a.info(panel, a.getString(R.string.health_off));
        panel.addView(a.soft(a.getString(R.string.health_manage), () -> {
            try {
                a.startActivity(new Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                        .putExtra(Intent.EXTRA_PACKAGE_NAME, a.getPackageName()));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                a.toast(a.getString(R.string.permission_settings));
            }
        }));
    }

    private static void request(MainActivity a, Metric metric) {
        try { a.requestPermissions(new String[]{metric.permission}, REQUEST); }
        catch (ActivityNotFoundException | SecurityException unavailable) { a.toast(a.getString(R.string.health_error)); }
    }

    void detach() {
        generation++;
        if (value != null) value.setText("");
        value = null;
    }

    void render(MainActivity a, ZoneId zone, LocalDate date) {
        if (!enabled(a)) return;
        LinearLayout panel = a.card(a.content);
        LinearLayout header = a.row();
        a.grow(header, a.text(a.getString(R.string.health_title), 17, Screen.INK, true));
        header.addView(a.soft(a.getString(R.string.refresh), () -> load(a, zone, date, false)));
        panel.addView(header);
        value = a.info(panel, "");
        load(a, zone, date, false);
    }

    void compact(MainActivity a, ZoneId zone, LocalDate date) {
        if (!enabled(a)) return;
        value = a.info(a.content, "");
        value.setSingleLine();
        value.setOnClickListener(v -> load(a, zone, date, true));
        load(a, zone, date, true);
    }

    private void load(MainActivity a, ZoneId zone, LocalDate date, boolean compact) {
        if (value == null || !enabled(a)) return;
        int current = ++generation;
        value.setText(R.string.health_reading);
        read(a, zone, date, snapshot -> {
            if (current != generation || value == null || a.isDestroyed() || !enabled(a)) return;
            StringBuilder display = new StringBuilder();
            for (Metric metric : Metric.values()) {
                if (!metric.granted(a)) {
                    if (!compact && snapshot.numbers.size() > 0)
                        display.append(display.length() > 0 ? "\n" : "").append(a.getString(metric.label))
                                .append("  ").append(a.getString(R.string.permission_off));
                    continue;
                }
                String number = snapshot.numbers.get(metric.unit);
                if (display.length() > 0) display.append(compact ? "   ·   " : "\n");
                display.append(a.getString(metric.label)).append("  ").append(number == null ? "—" : number);
            }
            if (display.length() == 0) value.setText(R.string.health_no_permission);
            else {
                if (!compact && snapshot.errors) display.append('\n').append(a.getString(R.string.health_error));
                if (!compact && snapshot.empty) display.append('\n').append(a.getString(R.string.health_empty));
                value.setText(display.toString());
            }
        });
    }

    void beforeSync(MainActivity a, Journal target, IntConsumer done) {
        if (!enabled(a) || Measurements.mappings(target).length() == 0) { done.accept(0); return; }
        LocalDate date = LocalDate.now(target.zone());
        read(a, target.zone(), date, snapshot -> {
            int skipped = 0;
            if (!a.isDestroyed() && a.journal == target && enabled(a) && a.foreground()) {
                for (Metric m : Metric.values()) if (!m.granted(a)) snapshot.numbers.remove(m.unit);
                try { skipped = Measurements.queue(target, date.toString(), snapshot.numbers); }
                catch (RuntimeException failed) { skipped = 1; }
            }
            done.accept(skipped);
        });
    }

    private static final class Snapshot {
        final Map<String, String> numbers = new LinkedHashMap<>();
        boolean errors, empty, finished;
        int pending;
    }

    private static void read(MainActivity a, ZoneId zone, LocalDate date, Consumer<Snapshot> done) {
        Snapshot snapshot = new Snapshot();
        Instant end = Instant.now(), start = date.atStartOfDay(zone).toInstant();
        if (Build.VERSION.SDK_INT < 34 || !date.equals(end.atZone(zone).toLocalDate()) || !end.isAfter(start)) {
            done.accept(snapshot);
            return;
        }
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable finish = () -> {
            if (snapshot.finished) return;
            snapshot.finished = true;
            if (snapshot.pending != 0) snapshot.errors = true;
            done.accept(snapshot);
        };
        // An absent or stalled provider must not delay the ordinary entry queue indefinitely.
        handler.postDelayed(finish, 4000);
        snapshot.pending = Metric.values().length;
        for (Metric metric : Metric.values()) {
            BiConsumer<String, Boolean> receive = (number, error) -> {
                if (snapshot.finished) return;
                if (number != null) snapshot.numbers.put(metric.unit, number);
                else if (error) snapshot.errors = true;
                else if (metric.granted(a)) snapshot.empty = true;
                if (--snapshot.pending == 0) {
                    handler.removeCallbacks(finish);
                    finish.run();
                }
            };
            if (metric.granted(a)) Api34.read(a, metric, start, end, receive);
            else receive.accept(null, false);
        }
    }

    // No origin filter: use Health Connect's aggregate including on-device steps where available.
    @TargetApi(34)
    static final class Api34 {
        static <T> AggregateRecordsRequest<T> request(Instant from, Instant until, AggregationType<T> type) {
            return new AggregateRecordsRequest.Builder<T>(new TimeInstantRangeFilter.Builder()
                    .setStartTime(from).setEndTime(until).build()).addAggregationType(type).build();
        }

        static void read(Context c, Metric metric, Instant from, Instant until, BiConsumer<String, Boolean> result) {
            try {
                HealthConnectManager client = c.getSystemService(HealthConnectManager.class);
                if (client == null) { result.accept(null, true); return; }
                switch (metric) {
                    case STEPS -> aggregate(c, client, from, until, StepsRecord.STEPS_COUNT_TOTAL,
                            n -> Long.toString(n), result);
                    case ENERGY -> aggregate(c, client, from, until, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL,
                            energy -> Measurements.decimal(energy.getInCalories() / 1000.0), result);
                    case EXERCISE -> aggregate(c, client, from, until, ExerciseSessionRecord.EXERCISE_DURATION_TOTAL,
                            ms -> Measurements.decimal(ms / 60000.0), result);
                }
            } catch (RuntimeException unavailable) { result.accept(null, true); }
        }

        private static <T> void aggregate(Context c, HealthConnectManager client, Instant from, Instant until,
                AggregationType<T> type, java.util.function.Function<T, String> format, BiConsumer<String, Boolean> result) {
            client.aggregate(request(from, until, type), c.getMainExecutor(), new OutcomeReceiver<>() {
                @Override public void onResult(AggregateRecordsResponse<T> response) {
                    T total = response.get(type);
                    result.accept(total == null ? null : format.apply(total), false);
                }
                @Override public void onError(HealthConnectException failure) { result.accept(null, true); }
            });
        }
    }
}
