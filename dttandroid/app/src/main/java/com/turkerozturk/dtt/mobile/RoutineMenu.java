package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.widget.*;
import org.json.JSONObject;
import java.time.DayOfWeek;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Locale;

final class RoutineMenu {
    private final MainActivity a;
    private final Journal journal;
    private final String current;
    private final Runnable refresh;
    private final Locale locale;

    RoutineMenu(MainActivity a, String current, Runnable refresh) {
        this.a = a;
        this.current = current;
        this.refresh = refresh;
        journal = a.journal;
        locale = a.getResources().getConfiguration().getLocales().get(0);
    }

    private String s(int label) { return a.getString(label); }
    private String name(Routines.Page page) { return page.id.isEmpty() ? s(R.string.r_default) : page.name; }
    private String time(int minutes) { return String.format(Locale.ROOT,"%02d:%02d",minutes/60,minutes%60); }
    private String day(int i) { return DayOfWeek.of(i+1).getDisplayName(TextStyle.SHORT, locale); }
    private String place(String id) {
        if (id.isEmpty()) return s(R.string.r_any);
        if (id.equals(Routines.OUTSIDE)) return s(R.string.r_outside);
        return a.editor.name(id) + " · #" + id;
    }

    private String summary(Routines.Rule rule) {
        var parts = new ArrayList<String>();
        if (!rule.place.isEmpty()) parts.add(place(rule.place));
        if (rule.start >= 0) parts.add(time(rule.start) + "–" + time(rule.end));
        if (rule.days != Routines.EVERY_DAY) {
            var days = new ArrayList<String>();
            for (int i=0; i<7; i++) if ((rule.days & (1<<i)) != 0) days.add(day(i));
            parts.add(String.join(" ", days));
        }
        return parts.isEmpty() ? s(R.string.r_manual) : String.join(" · ", parts);
    }

    private Routines latest() {
        if (journal != a.journal || !journal.profile.equals(Journal.active(a.vault))) throw Issue.EDIT_CHANGED.state();
        return new Routines(journal);
    }

    private void change(AlertDialog d, java.util.function.Consumer<Routines> action) {
        try {
            action.accept(latest());
            if (d != null) d.dismiss();
            refresh.run();
        } catch (RuntimeException e) { a.toast(s(R.string.fav_unavailable)); }
    }

    void step(int delta) {
        change(null, pages -> pages.select(pages.neighbor(current,delta).id));
    }

    void open(Routines pages) {
        var body = a.inset(12);
        var dialog = a.dialog(s(R.string.r_title), body, null, null);
        var auto = a.check(body, s(R.string.r_auto), pages.enabled());
        auto.setOnCheckedChangeListener((v,on) -> change(dialog, r -> r.automatic(on)));
        if (pages.enabled() && !pages.following())
            body.addView(a.primary(s(R.string.r_resume), () -> change(dialog, r -> r.automatic(true))));
        a.info(body, s(R.string.r_help));
        if (pages.following() && pages.pages().stream().anyMatch(p -> !p.rule.place.isEmpty())
                && VisitService.places(a) == null) a.info(body,s(R.string.r_no_fix));
        a.pair(body, a.primary(s(R.string.r_new), () -> { dialog.dismiss(); edit(pages, null, false); }),
                a.soft(s(R.string.r_copy), () -> { dialog.dismiss(); edit(pages, null, true); }));
        for (Routines.Page page : pages.pages()) {
            a.gap(body,6);
            var row = a.row();
            boolean active = current.equals(page.id);
            String label = (active ? "✓ " : "") + name(page);
            Runnable select = () -> change(dialog, r -> r.select(page.id));
            Button button = active ? a.primary(label,select) : a.soft(label,select);
            a.grow(row,button);
            if (!page.id.isEmpty()) {
                a.gap(row,4);
                var pencil = a.soft("✎", () -> { dialog.dismiss(); edit(pages,page,false); });
                pencil.setContentDescription(s(R.string.r_edit) + " · " + name(page));
                row.addView(pencil,a.dp(48),-2);
            }
            body.addView(row);
            if (!page.id.isEmpty()) a.info(body, summary(page.rule));
        }
        a.info(body, s(R.string.r_priority));
        a.pair(body, a.soft(s(R.string.layout_restore), () -> { dialog.dismiss(); a.layouts.choose(false,current); }),
                a.soft(s(R.string.r_export_all), () -> { dialog.dismiss(); a.layouts.exportAll(); }));
        a.info(body,s(R.string.r_plain));
    }

    private Button clock(int[] interval, int index) {
        var button = a.soft(time(interval[index]), () -> {});
        button.setOnClickListener(v -> {
            int n = interval[index];
            var picker = new TimePickerDialog(a, (view, hour, minute) -> {
                interval[index] = hour*60+minute;
                button.setText(time(interval[index]));
            },n/60,n%60,true);
            a.capturePolicy(picker.getWindow());
            picker.show();
        });
        return button;
    }

    private void edit(Routines pages, Routines.Page page, boolean copy) {
        boolean create = page == null;
        Routines.Rule rule = create ? Routines.Rule.MANUAL : page.rule;
        var body = a.inset(12);
        String initial = !create ? page.name : copy ? pages.unique(current.isEmpty() ? s(R.string.r_default) + " (2)" : name(pages.find(current))) : "";
        EditText name = a.input(body,s(R.string.r_name),initial,false);
        a.info(body,s(R.string.r_note));
        var timed = a.check(body,s(R.string.r_time) + " · " + journal.zone(),rule.start>=0);
        int[] range = rule.start>=0 ? new int[]{rule.start,rule.end} : new int[]{420,540};
        var hours = a.column();
        a.pair(hours,clock(range,0),clock(range,1));
        a.info(hours,s(R.string.r_overnight));
        body.addView(hours);
        hours.setVisibility(timed.isChecked() ? android.view.View.VISIBLE : android.view.View.GONE);
        timed.setOnCheckedChangeListener((v,on) -> hours.setVisibility(on ? android.view.View.VISIBLE : android.view.View.GONE));

        a.title(body,s(R.string.r_days));
        CheckBox[] days = new CheckBox[7];
        var row = a.row();
        for (int i=0; i<7; i++) {
            if (i==3) { body.addView(row); row = a.row(); }
            var cell = a.column();
            days[i] = a.check(cell,day(i),(rule.days & (1<<i)) != 0);
            a.grow(row,cell);
        }
        body.addView(row);
        a.pair(body, a.soft(s(R.string.r_week), () -> preset(days,31)),
                a.soft(s(R.string.r_weekend), () -> preset(days,96)));

        a.title(body,s(R.string.r_place));
        var ids = new ArrayList<String>();
        ids.add("");
        ids.add(Routines.OUTSIDE);
        JSONObject selected = Visits.settings(journal).optJSONObject("selected");
        if (a.catalog.places != null) for (String id : Journal.keys(a.catalog.places))
            if (a.catalog.topics.containsKey(id) && selected != null && selected.optBoolean(id)) ids.add(id);
        if (!ids.contains(rule.place)) ids.add(rule.place);
        var labels = new ArrayList<String>();
        for (String id : ids) labels.add(place(id));
        var place = new Spinner(a);
        place.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,labels));
        place.setSelection(ids.indexOf(rule.place));
        body.addView(place,-1,a.dp(52));
        a.info(body,s(R.string.r_geo));
        var first = create ? null : a.check(body,s(R.string.r_first),false);
        var delete = a.button(s(R.string.r_delete),0xffffece9,Screen.RED,()->{});
        if (!create) body.addView(delete);

        var form = a.dialog(s(create ? R.string.r_new : R.string.r_edit),body,s(R.string.save), d -> {
            String value = name.getText().toString().trim();
            if (!pages.available(value,create ? null : page.id) || value.equalsIgnoreCase(s(R.string.r_default))) {
                name.setError(s(R.string.r_bad_name));
                name.requestFocus();
                return;
            }
            int mask=0;
            for (int i=0; i<7; i++) if (days[i].isChecked()) mask |= 1<<i;
            if (mask==0 || (timed.isChecked() && range[0]==range[1])) { a.toast(s(R.string.r_invalid)); return; }
            if (create && pages.pages().size()>Routines.MAX_PAGES) { a.toast(s(R.string.r_limit)); return; }
            var changed = new Routines.Rule(mask,timed.isChecked()?range[0]:-1,timed.isChecked()?range[1]:-1,
                    ids.get(place.getSelectedItemPosition()));
            change(d, r -> {
                if (create) r.add(value,changed,copy ? r.load(current) : Favorites.restored(Json.obj()));
                else r.edit(page.id,value,changed,first.isChecked());
            });
        });
        if (!create) delete.setOnClickListener(v -> a.confirm(a.getString(R.string.r_confirm,page.name),
                () -> change(form, r -> r.remove(page.id))));
    }

    private void preset(CheckBox[] boxes,int mask) {
        for (int i=0; i<7; i++) boxes[i].setChecked((mask & (1<<i)) != 0);
    }
}
