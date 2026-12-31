package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.widget.*;
import java.time.LocalDate;
import java.util.*;

final class CommunicationImport {
    private static final int CALLS = 831, SMS = 832;
    private final MainActivity a;
    private Preview current;

    CommunicationImport(MainActivity activity) { a = activity; }

    boolean smsText() {
        return a.getSharedPreferences("display",0).getBoolean("smsText",false);
    }

    void options(LinearLayout panel, Runnable changed) {
        var body = a.check(panel,a.getString(R.string.comm_body),smsText());
        body.setOnCheckedChangeListener((v,on) -> {
            a.getSharedPreferences("display",0).edit().putBoolean("smsText",on).apply();
            changed.run();
        });
    }

    void open() {
        if (current == null) {
            current = new Preview();
            current.show();
        }
    }

    void permission(int code) {
        if (current != null && current.waiting == code && (code == CALLS || code == SMS)) {
            current.waiting = 0;
            current.load(code, false);
        }
    }

    private final class Preview {
        final Journal journal = a.journal;
        final LinearLayout panel = a.inset(12), results = a.column();
        final Set<PhoneEvents.Event> selected = new LinkedHashSet<>();
        LocalDate day = LocalDate.now(journal.zone());
        int waiting, generation;
        AlertDialog dialog;
        CheckBox gps;
        Button save;

        void show() {
            a.info(panel, a.getString(R.string.comm_hint));
            Button date = a.soft(day + " · " + journal.zone(), () -> {});
            date.setOnClickListener(v -> {
                DatePickerDialog picker = new DatePickerDialog(a, (p,y,m,d) -> {
                    day = LocalDate.of(y,m+1,d);
                    date.setText(day + " · " + journal.zone());
                    clear();
                }, day.getYear(),day.getMonthValue()-1,day.getDayOfMonth());
                a.showDialog(picker);
            });
            panel.addView(date, -1, -2);
            gps = a.check(panel,a.getString(R.string.comm_location),false);
            gps.setOnCheckedChangeListener((v,on) -> clear());
            options(panel,this::clear);
            a.pair(panel, a.soft(a.getString(R.string.comm_calls), () -> load(CALLS,true)),
                    a.soft(a.getString(R.string.comm_sms), () -> load(SMS,true)));
            panel.addView(results);
            dialog = a.dialog(a.getString(R.string.comm_title), panel, a.getString(R.string.comm_save,0), d -> commit());
            dialog.setOnDismissListener(d -> { if (current == this) current = null; });
            save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            count();
        }

        boolean active() {
            return current == this && dialog.isShowing() && !a.isDestroyed() && !a.isFinishing() && a.journal == journal;
        }

        void clear() {
            generation++;
            selected.clear();
            results.removeAllViews();
            count();
        }

        void count() {
            save.setEnabled(!selected.isEmpty());
            save.setText(a.getString(R.string.comm_save,selected.size()));
        }

        void load(int code, boolean ask) {
            if (!active()) return;
            clear();
            boolean sms = code == SMS;
            String permission = sms ? Manifest.permission.READ_SMS : Manifest.permission.READ_CALL_LOG;
            String name = a.getString(sms ? R.string.comm_sms : R.string.comm_calls);
            if (a.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                if (ask) {
                    waiting = code;
                    a.requestPermissions(new String[]{permission},code);
                } else denied(name);
                return;
            }
            int token = generation;
            LocalDate date = day;
            boolean include = gps.isChecked();
            boolean includeText = sms && smsText();
            a.info(results, name + " · " + a.getString(R.string.comm_loading));
            CapturePage.io.execute(() -> {
                try {
                    var rows = PhoneEvents.read(a, journal, date, sms, include, includeText);
                    a.runOnUiThread(() -> {
                        if (active() && token == generation) display(name, rows);
                    });
                } catch (RuntimeException unavailable) {
                    a.runOnUiThread(() -> { if (active() && token == generation) denied(name); });
                }
            });
        }

        void denied(String name) {
            results.removeAllViews();
            a.info(results, name + " · " + a.getString(R.string.comm_access));
            results.addView(a.soft(a.getString(R.string.comm_settings), () -> {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + a.getPackageName()));
                try { a.startActivity(intent); }
                catch (android.content.ActivityNotFoundException unavailable) { a.toast(a.getString(R.string.comm_access)); }
            }));
        }

        void display(String name, List<PhoneEvents.Event> rows) {
            results.removeAllViews();
            a.info(results, name + " · " + (rows.isEmpty() ? a.getString(R.string.comm_empty) : rows.size()));
            if (rows.isEmpty()) return;
            List<CheckBox> checks = new ArrayList<>();
            Button all = a.soft(a.getString(R.string.cap_all), () -> {
                boolean on = selected.isEmpty();
                for (CheckBox check : checks) check.setChecked(on);
            });
            results.addView(all);
            for (var row : rows) {
                String label = row.stamp + "\n" + row.text + (row.gps.isEmpty() ? "" : "\n" + row.gps);
                CheckBox check = a.check(results,label,false);
                checks.add(check);
                check.setOnCheckedChangeListener((v,on) -> {
                    if (on) selected.add(row); else selected.remove(row);
                    all.setText(selected.isEmpty() ? R.string.cap_all : R.string.cap_clear);
                    count();
                });
            }
        }

        void commit() {
            if (!active() || selected.isEmpty()) return;
            var rows = new ArrayList<>(selected);
            boolean include = gps.isChecked();
            dialog.dismiss();
            CapturePage.io.execute(() -> {
                try {
                    int added = new Captures(journal).importEvents(rows,include);
                    a.runOnUiThread(() -> {
                        if (a.isDestroyed() || a.isFinishing() || a.journal != journal) return;
                        a.toast(a.getString(R.string.comm_saved,added));
                        a.draftsImported();
                    });
                } catch (RuntimeException failed) {
                    a.runOnUiThread(() -> { if (!a.isDestroyed()) a.toast(a.getString(R.string.comm_failed)); });
                }
            });
        }
    }
}
