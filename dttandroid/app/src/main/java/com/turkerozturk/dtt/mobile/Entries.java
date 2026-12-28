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
    private final String[] states;
    private final MainActivity a;
    private String fileProfile, fileTopic, fileDay;

    Entries(MainActivity activity, Bundle saved) {
        a = activity;
        states = new String[]{a.getString(R.string.state_open), a.getString(R.string.state_done), a.getString(R.string.state_warning)};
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

    String name(String id) {
        Catalog.Topic topic = a.catalog.topics.get(id);
        return topic == null ? a.getString(R.string.topic_fallback, id) : topic.title;
    }

    String state(int status) {
        return status >= 0 && status < states.length ? states[status] : a.getString(R.string.state_other, status);
    }

    void row(LinearLayout parent, String date, String id, JSONObject slot, JSONObject value) {
        LinearLayout card = a.card(parent);
        String name = name(id);
        LinearLayout top = a.row();
        TextView title = a.text(name, 17, INK, true);
        a.grow(top, title);
        boolean done = value.optInt("status") == 1;
        Button quick = a.button(done ? a.getString(R.string.done) : a.getString(R.string.finish), done ? GREEN : LIGHT, done ? PAPER : GREEN, () -> {
            try {
                a.journal.edit(date, id, Journal.version(slot), obj("kind", "SET", "status", done ? 0 : 1));
                a.changed();
            } catch (IllegalStateException stale) { a.toast(a.message(stale)); }
        });
        top.addView(quick);
        card.addView(top);
        String extra = slot.has("conflict") ? " · " + a.getString(R.string.resolve)
                : Journal.count(slot) > 0 ? " · " + a.getString(R.string.waiting) : "";
        if (value.optInt("attachments") > 0) extra += " · " + a.getString(R.string.files_count, value.optInt("attachments"));
        a.info(card, Times.hms(value.optLong("seconds")) + "  ·  " + state(value.optInt("status")) + extra);
        if (!value.optString("note").isEmpty()) a.info(card, value.optString("note")).setMaxLines(3);
        LinearLayout actions = a.row();
        a.grow(actions, a.soft(a.getString(R.string.edit), () -> edit(id, date)));
        a.gap(actions, 5);
        a.grow(actions, a.primary(a.getString(R.string.add_duration), () -> oneTopic(id, name)));
        a.gap(actions, 5);
        a.grow(actions, a.soft(a.getString(R.string.add_file), () -> attach(date, id)));
        if (a.watches != null && !id.startsWith("-")) {
            Button watch = a.soft("⏱", () -> a.watches.choose(id));
            watch.setTextSize(19);
            watch.setContentDescription(a.getString(R.string.watch_topic, name));
            watch.setTooltipText(watch.getContentDescription());
            actions.addView(watch, a.dp(48), -2);
        }
        card.addView(actions);
    }

    void oneTopic(String id, String name) {
        a.beforeIdle(() -> assign(id, name));
    }

    private void assign(String id, String name) {
        Journal j = a.journal;
        long end = System.currentTimeMillis();
        long start = Journal.idleStart(j.clock(), end, j.zone());
        long amount = (end - start) / 1000;
        if (amount <= 0) { a.toast(a.getString(R.string.too_soon)); return; }
        String question = a.getString(R.string.assign_time, Times.hms(amount), name);
        if (start < Journal.idleStart(start, end, j.zone())) question += "\n" + a.getString(R.string.idle_split_days);
        a.confirm(question, () -> {
            try {
                LinkedHashMap<String, Long> share = new LinkedHashMap<>();
                share.put(id, amount);
                j.credit(start, end, share);
                a.credited();
            } catch (IllegalStateException stale) { a.toast(a.message(stale)); }
        });
    }

    void edit(String id, String date) {
        Journal j = a.journal;
        JSONObject slot = j.day(date).optJSONObject(id);
        JSONObject value = Journal.view(slot);
        JSONObject before = value == null ? obj() : value;
        LinearLayout body = a.inset(18);
        a.info(body, date + "  ·  " + (a.catalog.topics.containsKey(id) ? a.catalog.topics.get(id).path : "#" + id));
        Spinner status = new Spinner(a);
        boolean food = a.catalog.foods.containsKey(id);
        int oldStatus = food && value == null ? 1 : before.optInt("status");
        boolean unknown = oldStatus < 0 || oldStatus >= states.length;
        String[] choices = unknown ? new String[]{states[0], states[1], states[2], state(oldStatus)} : states;
        status.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, choices));
        status.setSelection(unknown ? states.length : oldStatus);
        body.addView(status, -1, a.dp(50));
        EditText amount = food ? a.input(body, a.getString(R.string.food_extra), "", false) : null;
        if (food) {
            amount.setHint("50   ·   b50   ·   2x30");
            String old = Food.first(before.optString("note"));
            if (!old.isEmpty()) a.info(body, a.getString(R.string.food_previous, old));
        }
        LinearLayout notes = a.column();
        EditText note = a.input(notes, a.getString(R.string.entry_note), before.optString("note"), true);
        if (food) {
            notes.setVisibility(View.GONE);
            body.addView(a.soft(a.getString(R.string.food_edit_note), () ->
                    notes.setVisibility(notes.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE)), -1, -2);
        }
        a.gps.tools(notes, note);
        body.addView(notes, -1, -2);
        EditText duration = a.input(body, a.getString(R.string.duration), Times.hms(before.optLong("seconds")), false);
        duration.setInputType(InputType.TYPE_CLASS_DATETIME | InputType.TYPE_DATETIME_VARIATION_TIME);
        a.info(body, a.getString(R.string.duration_tip));
        CheckBox file = a.check(body, a.getString(R.string.pick_file), false);
        Button delete = a.button(a.getString(R.string.delete_entry), 0xffffece9, RED, () -> {});
        if (value != null) body.addView(delete, -1, -2);
        AlertDialog form = a.dialog(name(id), body, a.getString(R.string.save), dialog -> {
            String text = note.getText().toString();
            if (text.length() > 65536) throw new IllegalArgumentException(a.getString(R.string.note_limit));
            long seconds = Times.duration(duration.getText().toString());
            JSONObject update = obj("kind", "SET");
            if (!text.equals(before.optString("note"))) set(update, "note", text);
            if (seconds != before.optLong("seconds")) set(update, "seconds", seconds);
            int choice = status.getSelectedItemPosition();
            if (choice >= 0 && choice < states.length && choice != oldStatus) set(update, "status", choice);
            if (amount != null && !amount.getText().toString().trim().isEmpty()) {
                var serving = Food.input(amount.getText().toString());
                if (serving == null) throw Issue.FOOD_AMOUNT.invalid();
                Food.check(text, serving.expression);
                // Pure additions can safely retry after a second device adds another serving.
                if (update.length() == 1) update = obj("kind", "FOOD", "note", serving.expression);
                else set(update, "note", Food.append(text, serving.expression));
            }
            if (food && value == null && "SET".equals(update.optString("kind"))) set(update, "status", choice);
            if (update.length() > 1 || value == null) j.edit(date, id, Journal.version(slot), update);
            dialog.dismiss();
            a.changed();
            if (file.isChecked()) attach(date, id);
        });
        delete.setOnClickListener(v -> a.confirm(a.getString(R.string.delete_question, date), () -> {
            try {
                j.edit(date, id, Journal.version(slot), obj("kind", "DELETE"));
                form.dismiss();
                a.changed();
            } catch (IllegalStateException stale) { a.toast(a.message(stale)); }
        }));
    }

    void topics() {
        LinearLayout details = a.card(a.content);
        Catalog c = a.catalog;
        if (c.unavailable) a.info(details, a.getString(R.string.catalog_retry) + " · " + c.diagnostic).setTextColor(RED);
        a.title(details, a.getString(R.string.topics_count, c.topics.size()));
        a.info(details, a.getString(R.string.catalog_summary, c.categories.size(), c.groups.size(), a.stamp(c.updated)));
        a.pair(details, a.primary(a.getString(R.string.refresh_catalog), () -> a.sync(true, true)), a.soft(a.getString(R.string.categories), () -> {
            LinearLayout panel = a.inset(18);
            a.title(panel, a.getString(R.string.groups));
            a.info(panel, String.join("\n", c.groups.values()));
            a.title(panel, a.getString(R.string.group_category));
            a.info(panel, String.join("\n", c.categories.values()));
            a.dialog(a.getString(R.string.local_catalog), panel, null, null);
        }));
        list(a.content, search(a.content), null, null);
    }

    void pick() {
        LinearLayout body = a.inset(16);
        EditText filter = search(body);
        AlertDialog dialog = a.dialog(a.getString(R.string.choose_topic), body, null, null);
        list(body, filter, dialog, null);
    }

    // AlertDialog checks for text editors when shown. Attach the filter before that check.
    private EditText search(LinearLayout parent) {
        EditText filter = a.input(parent, a.getString(R.string.filter), "", false);
        filter.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        return filter;
    }

    void chooseMapping(java.util.function.Consumer<String> choose) {
        LinearLayout panel = a.inset(16);
        EditText filter = search(panel);
        AlertDialog dialog = a.dialog(a.getString(R.string.choose_existing), panel, null, null);
        list(panel, filter, dialog, null, choose, false);
    }

    void chooseFavorites(LinkedHashSet<String> selected, Runnable save) {
        LinearLayout panel = a.inset(16);
        EditText filter = search(panel);
        AlertDialog dialog = a.dialog(a.getString(R.string.fav_choose), panel, a.getString(R.string.save), d -> {
            save.run();
            d.dismiss();
        });
        list(panel, filter, dialog, selected, null, true);
    }

    private void list(LinearLayout parent, EditText filter, AlertDialog dialog, LinkedHashSet<String> selected) {
        list(parent, filter, dialog, selected, null, false);
    }

    private void list(LinearLayout parent, EditText filter, AlertDialog dialog, LinkedHashSet<String> selected,
                      java.util.function.Consumer<String> choose, boolean favorites) {
        boolean entryPicker = !favorites && choose == null;
        Button options = a.soft(a.getString(R.string.filter_options), () -> {});
        Button create = a.soft(a.getString(R.string.create_topic), () -> {});
        LinearLayout tools = a.row();
        a.grow(tools, options);
        if (entryPicker) {
            a.gap(tools, 6);
            a.grow(tools, create);
        }
        parent.addView(tools);
        TextView stats = a.info(parent, "");
        LinearLayout rows = a.column();
        parent.addView(rows);
        List<Catalog.Topic> matching = new ArrayList<>();
        class Page {
            int shown;
            final JSONObject prefs = entryPicker ? a.journal.filters() : obj();
            boolean titles = prefs.optBoolean("titles", true), prefix = prefs.optBoolean("prefix");
            boolean food = prefs.optBoolean("food", true);
            String category = prefs.optString("category");

            void label() {
                options.setText(titles || prefix || !category.isEmpty() || !food
                        ? R.string.filters_active : R.string.filter_options);
            }

            void settings() {
                LinearLayout body = a.inset(16);
                CheckBox only = a.check(body, a.getString(R.string.title_only), titles);
                CheckBox start = a.check(body, a.getString(R.string.starts_with), prefix);
                CheckBox include = entryPicker ? a.check(body, a.getString(R.string.include_food), food) : null;
                List<String> choices = new ArrayList<>(a.catalog.categories.values());
                if (a.catalog.topics.keySet().stream().anyMatch(id -> id.startsWith("-"))) choices.add("Uncategorized");
                choices.add(0, a.getString(R.string.category_all));
                Spinner spinner = new Spinner(a);
                spinner.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, choices));
                spinner.setSelection(Math.max(0, choices.indexOf(category)));
                body.addView(spinner, -1, a.dp(56));
                a.dialog(a.getString(R.string.filter_options), body, a.getString(R.string.apply_filters), d -> {
                    titles = only.isChecked();
                    prefix = start.isChecked();
                    int index = spinner.getSelectedItemPosition();
                    category = index <= 0 ? "" : choices.get(index);
                    if (include != null) {
                        food = include.isChecked();
                        a.journal.filters(titles, prefix, category, food);
                    }
                    label();
                    d.dismiss();
                    refresh(filter.getText().toString());
                });
            }

            void create() {
                String name = filter.getText().toString().trim();
                if (name.isEmpty() || name.length() > 255 || name.chars().anyMatch(Character::isISOControl)) {
                    a.toast(a.getString(R.string.invalid_topic));
                    return;
                }
                a.confirm(a.getString(R.string.create_question, name), () -> {
                    String id = a.journal.draft(name);
                    a.catalog = new Catalog(a.journal.catalog());
                    if (selected != null) {
                        selected.add(id);
                        category = "";
                        label();
                        refresh(name);
                    } else {
                        if (dialog != null) dialog.dismiss();
                        else refresh(name);
                        edit(id, a.journal.today());
                    }
                });
            }

            void refresh(String query) {
                String trimmed = query.trim();
                String folded = Catalog.fold(trimmed);
                String[] terms = folded.split("\\s+");
                matching.clear();
                boolean exact = false;
                for (Catalog.Topic t : a.catalog.topics.values()) {
                    if (choose != null && t.id.startsWith("-")) continue;
                    if (t.title.trim().equalsIgnoreCase(trimmed)) exact = true;
                    if (!food && a.catalog.foods.containsKey(t.id)) continue;
                    if (Catalog.match(t, terms, prefix ? folded : "", titles, category)) matching.add(t);
                }
                create.setEnabled(!exact && !folded.isEmpty());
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
                    String tag = t.id.startsWith("-") ? a.getString(R.string.waiting) : "#" + t.id;
                    label.addView(a.text(t.path + "  ·  " + tag, 12, SUB, false));
                    a.grow(line, label);
                    if (selected == null) {
                        if (dialog == null) {
                            Button pencil = a.soft("✎", () -> new TopicEditor(a, t.id).open());
                            pencil.setContentDescription(a.getString(R.string.te_edit) + " " + t.title);
                            line.addView(pencil, a.dp(48), -2);
                        }
                        Button add = a.soft("＋", () -> {
                            if (dialog != null) dialog.dismiss();
                            if (choose == null) edit(t.id, a.journal.today());
                            else choose.accept(t.id);
                        });
                        add.setContentDescription(a.getString(R.string.for_topic, t.title));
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
                    Button more = a.soft(a.getString(R.string.more), () -> {});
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
        if (!a.catalog.categories.containsValue(page.category) && !("Uncategorized".equals(page.category) &&
                a.catalog.topics.keySet().stream().anyMatch(id -> id.startsWith("-")))) page.category = "";
        page.label();
        options.setOnClickListener(v -> page.settings());
        create.setOnClickListener(v -> page.create());
        a.watch(filter, page::refresh);
        page.refresh("");
    }

    void split() {
        a.beforeIdle(this::pickTime);
    }

    private void pickTime() {
        Journal journal = a.journal;
        long end = System.currentTimeMillis();
        long since = Journal.idleStart(journal.clock(), end, journal.zone());
        long total = (end - since) / 1000;
        if (total <= 0) { a.toast(a.getString(R.string.too_soon)); return; }
        LinkedHashSet<String> picked = new LinkedHashSet<>();
        LinearLayout body = a.inset(16);
        a.info(body, a.getString(R.string.pick_multiple));
        if (since < Journal.idleStart(since, end, journal.zone())) a.info(body, a.getString(R.string.idle_split_days));
        EditText filter = search(body);
        AlertDialog dialog = a.dialog(a.getString(R.string.split_title, Times.hms(total)), body, a.getString(R.string.split), d -> {
            if (picked.isEmpty() || picked.size() > Math.min(total, 30)) {
                throw new IllegalArgumentException(a.getString(R.string.split_limit, Math.min(total, 30)));
            }
            shares(d, journal, picked, since, end, total);
        });
        list(body, filter, dialog, picked);
    }

    private void shares(AlertDialog picker, Journal journal, LinkedHashSet<String> selected, long start, long end, long total) {
        LinearLayout body = a.inset(18);
        a.info(body, a.getString(R.string.split_tip));
        LinkedHashMap<String, EditText> fields = new LinkedHashMap<>();
        for (String id : selected) {
            long amount = Journal.share(total, selected.size(), fields.size());
            EditText input = a.input(body, a.getString(R.string.share_label, name(id)), Times.hms(amount), false);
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
            } catch (IllegalArgumentException e) { balance.setText(a.message(e)); }
        };
        for (EditText input : fields.values()) a.watch(input, value -> refresh.run());
        refresh.run();
        body.addView(a.soft(a.getString(R.string.split_evenly), () -> {
            int index = 0;
            for (EditText input : fields.values()) input.setText(Times.hms(Journal.share(total, fields.size(), index++)));
        }));
        a.dialog(a.getString(R.string.total, Times.hms(total)), body, a.getString(R.string.apply_time), d -> {
            LinkedHashMap<String, Long> shares = new LinkedHashMap<>();
            for (String id : selected) shares.put(id, Times.duration(fields.get(id).getText().toString()));
            journal.credit(start, end, shares);
            d.dismiss();
            picker.dismiss();
            a.credited();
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
        a.toast(a.getString(R.string.copy_file));
        Sync.worker.execute(() -> {
            try {
                String name = "attachment.bin";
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
                        a.toast(a.getString(R.string.file_saved));
                        a.changed();
                    }
                });
            } catch (Exception failure) {
                a.runOnUiThread(() -> a.toast(a.getString(R.string.file_failed)));
            }
        });
    }

    void pending() {
        LinearLayout header = a.card(a.content);
        a.title(header, a.getString(R.string.queue_title));
        a.info(header, a.getString(R.string.queue_tip));
        a.info(header, SyncStatus.describe(a, a.vault.get("sync/" + a.journal.profile)));
        header.addView(a.primary(a.getString(R.string.sync_now), () -> a.sync(false, true)));
        List<Journal.Pending> items = a.journal.pending();
        int watches = new TimerBook(a.journal).waiting();
        if (watches > 0) header.addView(a.soft(a.getString(R.string.watch_pending, watches), a.watches::open));
        else if (items.isEmpty()) a.info(a.content, a.getString(R.string.empty_queue));
        for (Journal.Pending item : items) {
            LinearLayout card = a.card(a.content);
            a.title(card, name(item.topic));
            a.info(card, a.getString(R.string.edit_count, item.date, Journal.count(item.slot)));
            a.info(card, a.getString(R.string.phone_copy, describe(Journal.view(item.slot)))).setTextIsSelectable(true);
            for (int i = 0; i < Journal.count(item.slot); i++) {
                JSONObject edit = item.slot.optJSONArray("queue").optJSONObject(i);
                if (edit.has("filename")) a.info(card, a.getString(R.string.attachment, edit.optString("filename")));
            }
            JSONObject remote = item.slot.optJSONObject("conflict");
            if (item.slot.has("rejected")) {
                if (item.topic.startsWith("-")) {
                    a.info(card, a.getString(R.string.draft_conflict)).setTextColor(RED);
                    card.addView(a.soft(a.getString(R.string.choose_existing), () -> chooseMapping(id ->
                            a.confirm(a.getString(R.string.retarget, name(item.topic), name(id)), () -> {
                                try {
                                    a.journal.resolveDraft(item.topic, Long.parseLong(id));
                                    a.catalog = new Catalog(a.journal.catalog());
                                    a.show(MainActivity.QUEUE);
                                    a.sync(false, true);
                                } catch (IllegalStateException stale) { a.toast(a.message(stale)); }
                            }))));
                } else a.info(card, SyncStatus.rejection(a, item.slot)).setTextColor(RED);
                card.addView(a.soft(a.getString(R.string.cancel_local), () -> a.confirm(
                        a.getString(R.string.discard_question), () -> {
                    try {
                        a.journal.cancelRejected(item);
                        a.queueChanged();
                        a.show(MainActivity.QUEUE);
                    } catch (IllegalStateException stale) { a.toast(a.message(stale)); }
                })));
            } else if (remote != null) {
                if (item.slot.optBoolean("overlap")) {
                    JSONObject add = item.slot.optJSONArray("queue").optJSONObject(0);
                    a.info(card, a.getString(R.string.overlap, a.stamp(add.optLong("start")),
                            Times.hms(add.optLong("seconds")))).setTextColor(RED);
                }
                a.info(card, a.getString(R.string.server_changed, describe(remote.optLong("id") == 0 ? null : remote))).setTextIsSelectable(true);
                a.pair(card, a.soft(a.getString(R.string.take_server), () -> resolve(item, false)),
                        a.primary(a.getString(R.string.take_phone), () -> resolve(item, true)));
            }
        }
    }

    private String describe(JSONObject value) {
        return value == null ? a.getString(R.string.missing_entry) : state(value.optInt("status")) + " · " + Times.hms(value.optLong("seconds"))
                + " · " + a.getString(R.string.files_count, value.optInt("attachments")) + "\n" + value.optString("note");
    }

    private void resolve(Journal.Pending item, boolean local) {
        a.confirm(local ? a.getString(item.slot.optBoolean("overlap")
                ? R.string.overlap_confirm : R.string.use_phone_question)
                : a.getString(R.string.use_server_question), () -> {
            try {
                a.journal.resolve(item, local);
                a.queueChanged();
                a.show(MainActivity.QUEUE);
                if (local) a.sync(false, true);
            } catch (IllegalStateException failure) { a.toast(a.message(failure)); }
        });
    }
}
