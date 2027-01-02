package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.widget.*;
import org.json.JSONObject;
import static com.turkerozturk.dtt.mobile.Json.obj;
import static com.turkerozturk.dtt.mobile.Screen.*;

/** The same actions are available from a favorite, a related topic and the category browser. */
final class QuickEntry {
    static void open(MainActivity a, String id, Runnable settings) {
        Journal journal = a.journal;
        if (!a.catalog.topics.containsKey(id)) {
            a.toast(a.getString(R.string.edit_changed));
            return;
        }
        String name = a.editor.name(id), today = journal.today();
        JSONObject slot = journal.day(today).optJSONObject(id);
        JSONObject value = Journal.view(slot);
        boolean done = value != null && value.optInt("status") == 1;
        LinearLayout body = a.inset(16);
        a.title(body, name).setTextSize(ChoiceTiles.size(a));
        Button related = ChoiceTiles.related(a);
        a.info(body, a.catalog.topics.get(id).path + "  ·  #" + id);
        String state = value == null ? a.getString(R.string.missing_entry)
                : a.editor.state(value.optInt("status")) + "  ·  " + Times.hms(value.optLong("seconds"));
        a.info(body, today + "  ·  " + state);
        if (value != null && !value.optString("note").isEmpty()) {
            TextView note = a.info(body, value.optString("note"));
            note.setMaxLines(3);
            note.setTextSize(ChoiceTiles.size(a));
        }
        long now = System.currentTimeMillis();
        long start = Journal.idleStart(journal.clock(), now, journal.zone());
        Button time = a.button(a.getString(R.string.add_time) + "  " + Times.hms((now - start) / 1000), AMBER, INK, () -> {});
        time.setTextSize(18);
        body.addView(related, -1, -2);
        a.gap(body, 6);
        boolean food = a.catalog.foods.containsKey(id);
        Button number = a.button(a.getString(food ? R.string.amount_food : R.string.amount_open),
                0xff115689, PAPER, () -> {});
        number.setTextSize(ChoiceTiles.size(a));
        body.addView(number,-1,-2);
        a.gap(body, 6);
        body.addView(time,-1,-2);
        a.gap(body, 8);
        Button status = a.primary(a.getString(done ? R.string.fav_reopen : R.string.finish), () -> {});
        Button edit = a.soft(a.getString(R.string.fav_entry), () -> {});
        a.pair(body, status, edit);
        a.gap(body, 8);
        Button tileSettings = a.soft(a.getString(R.string.fav_edit), () -> {});
        Button watch = a.soft("⏱ " + a.getString(R.string.watch_title), () -> {});
        if (!id.startsWith("-") && settings != null) a.pair(body, watch, tileSettings);
        else if (settings != null) body.addView(tileSettings,-1,-2);
        else if (!id.startsWith("-")) body.addView(watch,-1,-2);
        AlertDialog dialog = a.dialog(a.getString(R.string.tab_today), body, null, null);
        number.setOnClickListener(v -> {
            if (journal != a.journal || !today.equals(journal.today())) {
                a.toast(a.getString(R.string.edit_changed));
                return;
            }
            ValueDialog.open(a,id,dialog::dismiss);
        });
        related.setOnClickListener(v -> TopicChoices.byTag(a, id, false, choice -> {
            dialog.dismiss();
            if (journal == a.journal) open(a, choice, null);
        }));
        watch.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal) a.watches.choose(id);
        });
        time.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal) a.editor.oneTopic(id, name);
            else a.toast(a.getString(R.string.edit_changed));
        });
        edit.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal && today.equals(journal.today())) a.editor.edit(id, today);
            else a.toast(a.getString(R.string.edit_changed));
        });
        tileSettings.setOnClickListener(v -> {
            dialog.dismiss();
            if (settings != null) settings.run();
        });
        status.setOnClickListener(v -> {
            dialog.dismiss();
            try {
                if (!journal.today().equals(today) || journal != a.journal) throw Issue.EDIT_CHANGED.state();
                journal.edit(today, id, Journal.version(slot), obj("kind", "SET", "status", done ? 0 : 1));
                a.changed();
            } catch (IllegalStateException e) { a.toast(a.message(e)); }
        });
    }
}
