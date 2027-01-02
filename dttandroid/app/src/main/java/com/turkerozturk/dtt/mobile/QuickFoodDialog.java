package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.*;
import java.util.LinkedHashMap;

/** Independent scratch text. Only the final review commits topics and portions. */
final class QuickFoodDialog {
    private final MainActivity a;
    private final Journal journal;
    private final EditText input;
    private final LinearLayout rows;
    private final AlertDialog dialog;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable update = this::render;
    private QuickFood list;
    private String saved;

    QuickFoodDialog(MainActivity activity, Runnable closed) {
        a = activity;
        journal = a.journal;
        var panel = a.inset(16);
        saved = journal.quickList();
        input = a.input(panel, a.getString(R.string.qf_hint), saved, true);
        input.setHint(a.getString(R.string.qf_example));
        input.setMaxLines(7);
        input.setSelection(input.length());
        rows = a.column();
        panel.addView(rows);
        dialog = a.dialog(a.getString(R.string.qf_title), panel, a.getString(R.string.qf_submit), d -> review());
        dialog.setOnDismissListener(d -> { handler.removeCallbacks(update); flush(); closed.run(); });
        a.watch(input, ignored -> {
            handler.removeCallbacks(update);
            handler.postDelayed(update, 240);
        });
        render();
    }

    void flush() {
        String raw = input.getText().toString();
        if (!raw.equals(saved)) {
            journal.saveQuick(raw);
            saved = raw;
        }
    }

    private void render() {
        handler.removeCallbacks(update);
        flush();
        list = new QuickFood(saved, a.catalog);
        rows.removeAllViews();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(list.valid);
        if (!a.catalog.foodCatalog) a.info(rows, a.getString(R.string.food_upgrade));
        for (var line : list.lines) {
            String name = line.id == null ? line.name : a.editor.name(line.id);
            String status = line.error != 0 ? a.getString(line.error)
                    : (line.id == null ? a.getString(R.string.qf_new) + " · " : "")
                    + (line.portion == null ? a.getString(R.string.qf_only) : line.portion.expression + " g");
            var button = a.soft(name + "\n" + status, () -> edit(line));
            button.setTextSize(ChoiceTiles.size(a));
            if (line.error != 0) button.setTextColor(Screen.RED);
            rows.addView(button, -1, -2);
            a.gap(rows, 4);
        }
    }

    private void edit(QuickFood.Line line) {
        if (!list.raw.equals(input.getText().toString())) { render(); return; }
        if (line.choices.size() > 1) {
            var labels = new LinkedHashMap<String,String>();
            for (String id : line.choices)
                labels.put(id, a.editor.name(id));
            new ChoiceTiles(a).show(a.getString(R.string.qf_choose),labels,"",id -> replace(line,id,line.amount),null);
            return;
        }
        var body = a.inset(16);
        String id = line.id;
        var amount = a.input(body, a.getString(R.string.food_amount), line.amount, false);
        amount.setSelection(amount.length());
        AmountPad.add(a, body, amount, true);
        FoodSteps.add(a, body, amount, a.catalog.foods.get(id));
        var related = ChoiceTiles.related(a);
        var topic = a.soft(a.getString(R.string.te_edit), () -> {});
        if (id != null) {
            body.addView(related, -1, -2);
            body.addView(topic, -1, -2);
        }
        var editor = a.dialog(line.name, body, a.getString(R.string.save), d -> {
            if (replace(line, id, amount.getText().toString().trim())) d.dismiss();
        });
        related.setOnClickListener(v -> TopicChoices.byTag(a, id, true, choice -> {
            if (replace(line, choice, amount.getText().toString().trim())) editor.dismiss();
        }));
        topic.setOnClickListener(v -> {
            if (!replace(line, id, amount.getText().toString().trim())) return;
            editor.dismiss();
            dialog.dismiss();
            new TopicEditor(a, id).open();
        });
    }

    private boolean replace(QuickFood.Line line, String id, String amount) {
        if (!dialog.isShowing() || !list.raw.equals(input.getText().toString())) return false;
        if (!amount.isEmpty() && Food.input(amount) == null && !amount.matches("0+(?:[.,]0*)?")) {
            a.toast(a.getString(R.string.food_amount_error));
            return false;
        }
        String title = line.name;
        if (id != null && a.catalog.foods.containsKey(id)) {
            var index = new FoodPlan.Index(a.catalog);
            title = index.title(id);
            if (!amount.isEmpty() && !index.matches(title + " " + amount).isEmpty()) title = "#" + id + " " + title;
        }
        var portion = Food.input(amount);
        input.setText(list.replace(line, title, portion == null ? amount : portion.expression));
        input.setSelection(input.length());
        render();
        return true;
    }

    private void review() {
        if (!list.raw.equals(input.getText().toString())) { render(); return; }
        QuickFood request = list;
        String date = journal.today();
        String message = a.getString(R.string.qf_review, date, request.create.size(), request.portions.size());
        a.confirm(message + "\n\n" + request.raw, () -> {
            try {
                if (!dialog.isShowing() || journal != a.journal) return;
                journal.recordQuick(date, request);
                dialog.dismiss();
                a.catalog = new Catalog(journal.catalog());
                a.changed();
            } catch (IllegalArgumentException | IllegalStateException problem) {
                a.toast(a.message(problem));
                a.catalog = new Catalog(journal.catalog());
                render();
            }
        });
    }
}
