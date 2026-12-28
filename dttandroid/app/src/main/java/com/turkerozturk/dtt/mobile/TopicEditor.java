package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.text.InputType;
import android.widget.*;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.function.Consumer;
import static com.turkerozturk.dtt.mobile.Json.*;

final class TopicEditor {
    final MainActivity a;
    final Journal journal;
    final String id;
    private boolean busy;

    TopicEditor(MainActivity activity, String topic) {
        a = activity;
        journal = a.journal;
        id = topic;
    }

    void open() {
        if (!id.startsWith("-")) { request(id, null, this::form); return; }
        JSONObject draft = journal.drafts().optJSONObject(id);
        if (draft == null || draft.optBoolean("sending")) { a.toast(a.getString(R.string.te_frozen)); return; }
        JSONObject f = draft.optJSONObject("fields");
        form(obj("edit", true, "operation", draft.optString("operation"),
                "fields", f != null ? f : obj("name", draft.optString("name"))));
    }

    private void request(String path, JSONObject data, Consumer<JSONObject> success) {
        if (busy || a.journal != journal) return;
        busy = true;
        a.toast(a.getString(R.string.te_wait));
        Sync.worker.execute(() -> {
            try {
                JSONObject result = new MobileApi(journal.config()).topic(path, data, null);
                a.runOnUiThread(() -> {
                    busy = false;
                    if (!a.isDestroyed() && !a.isFinishing() && a.journal == journal) success.accept(result);
                });
            } catch (Exception failure) {
                a.runOnUiThread(() -> {
                    busy = false;
                    if (a.isDestroyed()) return;
                    int code = failure instanceof MobileApi.Failure e ? e.status : 0;
                    a.toast(code == 403 ? a.getString(R.string.te_denied)
                            : code == 409 ? a.getString(R.string.te_conflict) : a.message(failure));
                });
            }
        });
    }

    private void form(JSONObject data) {
        JSONObject f = data.optJSONObject("fields");
        if (f == null) { a.toast(a.getString(R.string.te_invalid)); return; }
        boolean draft = id.startsWith("-"), edit = data.optBoolean("edit");
        LinearLayout body = a.inset(16);
        if (draft) a.info(body, a.getString(R.string.te_draft));
        EditText name = a.input(body, a.getString(R.string.te_name), f.optString("name"), false);
        name.setEnabled(edit);
        var keys = new ArrayList<>(a.catalog.categories.keySet());
        String current = f.isNull("categoryId") ? "" : f.optString("categoryId");
        if (!keys.contains(current)) keys.add(0, current);
        var labels = new ArrayList<String>();
        for (String key : keys) labels.add(a.catalog.categories.getOrDefault(key, key.isEmpty() ? "Uncategorized" : "#"+key));
        Spinner category = new Spinner(a);
        category.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, labels));
        category.setSelection(keys.indexOf(current));
        LinearLayout details = a.column();
        if (edit) body.addView(details, -1, -2);
        a.info(details, a.getString(R.string.categories));
        details.addView(category, -1, -2);
        EditText description = a.input(details, a.getString(R.string.te_description), f.optString("description"), true);
        LinearLayout tools = a.row();
        for (String kind : new String[]{"#food","#place","#contact"})
            a.grow(tools, a.soft(kind, () -> TopicWizard.show(a, description, kind)));
        details.addView(tools);
        details.addView(a.soft(a.getString(R.string.scan_code), () -> a.topicFiles.scan(description, false, false)));
        EditText tags = a.input(details, a.getString(R.string.te_tags), f.optString("tags"), true);
        EditText days = a.input(details, a.getString(R.string.te_days), f.isNull("days") ? "" : f.optString("days"), false);
        days.setInputType(InputType.TYPE_CLASS_NUMBER);
        CheckBox attach = draft ? a.check(body, a.getString(R.string.pick_file), false) : null;
        if (data.optBoolean("upload")) {
            a.info(body, a.getString(R.string.te_upload));
            a.pair(body, a.soft(a.getString(R.string.te_file), () -> a.topicFiles.pick(id, null, false)),
                    a.soft(a.getString(R.string.te_camera), () -> a.topicFiles.pick(id, null, true)));
        }
        Button remove = a.button(a.getString(R.string.te_remove), 0xffffece9, Screen.RED, () -> {});
        if (data.optBoolean("delete")) body.addView(remove);
        JSONObject change = obj("id", Long.parseLong(id), "revision", data.optString("revision"));
        AlertDialog dialog = a.dialog(a.getString(R.string.te_edit) + " · #" + id, body,
                edit ? a.getString(R.string.save) : null, d -> {
            String title = name.getText().toString().trim(), day = days.getText().toString().trim();
            if (title.isEmpty() || title.length() > 255 || title.chars().anyMatch(Character::isISOControl)
                    || description.length() > 65536 || tags.length() > 16384 ||
                    (!day.isEmpty() && (!day.matches("[0-9]{1,6}") || Integer.parseInt(day) > 365000))) {
                a.toast(a.getString(R.string.te_invalid)); return;
            }
            String cat = keys.get(category.getSelectedItemPosition());
            JSONObject fields = obj("name", title, "description", description.getText().toString(), "tags", tags.getText().toString());
            if (!cat.isEmpty()) set(fields, "categoryId", Long.parseLong(cat));
            if (!day.isEmpty()) set(fields, "days", Long.parseLong(day));
            if (draft) {
                journal.changeDraft(id, data.optString("operation"), fields,
                        !cat.isEmpty() || description.length() > 0 || tags.length() > 0 || !day.isEmpty());
                a.catalog = new Catalog(journal.catalog());
                d.dismiss();
                a.show(MainActivity.TOPICS);
                if (attach.isChecked()) a.topicFiles.choose(id, null);
                if (journal.config().optBoolean("auto")) SyncJob.schedule(a);
            } else {
                set(change, "fields", fields);
                request("edit", change, result -> saved(d, R.string.te_saved));
            }
        });
        remove.setOnClickListener(v -> a.confirm(a.getString(R.string.te_confirm) + "\n" + f.optString("name"), () -> {
            if (journal.photos().has(id)) { a.toast(a.getString(R.string.te_pending)); return; }
            for (Journal.Pending pending : journal.pending()) if (id.equals(pending.topic)) {
                a.toast(a.getString(R.string.te_pending)); return;
            }
            request("delete", obj("id", Long.parseLong(id), "revision", data.optString("revision")),
                    result -> saved(dialog, R.string.te_deleted));
        }));
    }

    private void saved(AlertDialog dialog, int label) {
        dialog.dismiss();
        a.toast(a.getString(label));
        a.sync(true, true);
    }
}
