package com.turkerozturk.dtt.mobile;

import android.annotation.TargetApi;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.health.connect.AggregateRecordsRequest;
import android.health.connect.AggregateRecordsResponse;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.DataOrigin;
import android.health.connect.datatypes.StepsRecord;
import android.os.Build;
import android.os.OutcomeReceiver;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.BiConsumer;

/** Foreground-only, opt-in display. No entry, sync or vault access. */
final class SamsungSteps {
    static final int REQUEST = 78;
    static final String READ = "android.permission.health.READ_STEPS";
    static final String SOURCE = "com.sec.android.app.shealth";
    private int generation;
    private TextView value;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("display", Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return Build.VERSION.SDK_INT >= 34 && prefs(c).getBoolean("samsungSteps", false);
    }

    private static boolean granted(Context c) {
        return c.checkSelfPermission(READ) == PackageManager.PERMISSION_GRANTED;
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
        TextView state = a.info(panel, a.getString(status(a)));
        toggle.setOnCheckedChangeListener((button, checked) -> {
            prefs(a).edit().putBoolean("samsungSteps", checked).apply();
            state.setText(status(a));
            if (checked && !granted(a)) {
                try { a.requestPermissions(new String[]{READ}, REQUEST); }
                catch (ActivityNotFoundException | SecurityException unavailable) { state.setText(R.string.health_error); }
            }
        });
        panel.addView(a.soft(a.getString(R.string.health_manage), () -> {
            try {
                a.startActivity(new Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                        .putExtra(Intent.EXTRA_PACKAGE_NAME, a.getPackageName()));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                a.toast(a.getString(R.string.permission_settings));
            }
        }));
    }

    private static int status(Context c) {
        if (!enabled(c)) return R.string.health_off;
        return granted(c) ? R.string.health_on : R.string.health_no_permission;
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
        header.addView(a.soft(a.getString(R.string.refresh), () -> load(a, zone, date)));
        panel.addView(header);
        value = a.info(panel, "");
        load(a, zone, date);
    }

    private void load(MainActivity a, ZoneId zone, LocalDate date) {
        if (value == null || !enabled(a)) return;
        int current = ++generation;
        if (!granted(a)) {
            value.setText(R.string.health_no_permission);
            return;
        }
        Instant end = Instant.now();
        Instant start = date.atStartOfDay(zone).toInstant();
        if (!date.equals(end.atZone(zone).toLocalDate()) || !end.isAfter(start)) {
            value.setText(R.string.health_empty);
            return;
        }
        value.setText(R.string.health_reading);
        Api34.read(a, start, end, (count, error) -> {
            if (current != generation || value == null || a.isDestroyed() || !enabled(a)) return;
            if (!granted(a)) value.setText(R.string.health_no_permission);
            else if (error) value.setText(R.string.health_error);
            else if (count == null) value.setText(R.string.health_empty);
            else {
                NumberFormat format = NumberFormat.getIntegerInstance(a.getResources().getConfiguration().getLocales().get(0));
                value.setText(a.getString(R.string.health_total, format.format(count)));
            }
        });
    }

    // Isolate all platform Health Connect types from pre-34 class loading.
    @TargetApi(34)
    static final class Api34 {
        static AggregateRecordsRequest<Long> request(Instant from, Instant until) {
            return new AggregateRecordsRequest.Builder<Long>(new TimeInstantRangeFilter.Builder()
                    .setStartTime(from).setEndTime(until).build())
                    .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL)
                    .addDataOriginsFilter(new DataOrigin.Builder().setPackageName(SOURCE).build())
                    .build();
        }

        static void read(Context c, Instant from, Instant until, BiConsumer<Long, Boolean> result) {
            try {
                HealthConnectManager client = c.getSystemService(HealthConnectManager.class);
                if (client == null) { result.accept(null, true); return; }
                client.aggregate(request(from, until), c.getMainExecutor(), new OutcomeReceiver<>() {
                    @Override public void onResult(AggregateRecordsResponse<Long> response) {
                        result.accept(response.get(StepsRecord.STEPS_COUNT_TOTAL), false);
                    }

                    @Override public void onError(HealthConnectException failure) { result.accept(null, true); }
                });
            } catch (RuntimeException unavailable) {
                // Some devices lack a working Health Connect service even on API 34+.
                result.accept(null, true);
            }
        }
    }
}
