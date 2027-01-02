package com.turkerozturk.dtt.mobile;

import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.NumberFormat;

import static com.turkerozturk.dtt.mobile.Screen.*;

/** One local shopping-board style plan per server. Only explicit additions reach the journal. */
final class FoodPage {
    private static final int[] MACROS = {Food.PROTEIN, Food.CARB, Food.FAT};
    private static final int[] COLORS = {0xff007568, 0xff3466ab, 0xffb86519};
    private static final int[] LABELS = {R.string.food_energy, R.string.food_fat, R.string.food_carb,
            R.string.food_protein, R.string.food_fiber, R.string.food_sodium, R.string.food_saturated, R.string.food_sugar};
    private final MainActivity a;
    final Journal journal;
    private final NumberFormat format;
    private final LinearLayout summary, breakdown, preview, recorded;
    private final EditText input;
    private final TextView notice, dateLabel;
    private final LinearLayout planPanel;
    private final Button planToggle;
    private final Button commit;
    private FoodPlan.Index index;
    private FoodPlan plan;
    private QuickFoodDialog quick;
    private Food.Totals today;
    private String date, saved;
    private int selected;
    private boolean closed;
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable update = this::readInput;

    FoodPage(MainActivity a) {
        this.a = a;
        journal = a.journal;
        format = NumberFormat.getNumberInstance(a.getResources().getConfiguration().getLocales().get(0));
        format.setMaximumFractionDigits(2);
        format.setGroupingUsed(false);
        LinearLayout board = a.card(a.content);
        dateLabel = a.text("", 13, SUB, true);
        board.addView(dateLabel);
        a.gap(board, 6);
        summary = a.row();
        board.addView(summary);
        breakdown = a.column();
        board.addView(breakdown);
        LinearLayout actions = a.card(a.content);
        var pick = a.primary(a.getString(R.string.tiles_food_today),this::todayPicker);
        pick.setTextSize(ChoiceTiles.size(a));
        actions.addView(pick,-1,-2);
        a.gap(actions,6);
        a.pair(actions, a.soft(a.getString(R.string.qf_title), () -> quick = new QuickFoodDialog(a, () -> quick = null)),
                a.soft(a.getString(R.string.qf_facts), () -> new ChoiceTiles(a).show(a.getString(R.string.qf_facts),
                        foodNames(),"",id -> new TopicEditor(a,id).open(),null)));
        a.gap(actions,6);
        var toggle = a.soft("", () -> {});
        toggle.setTextSize(18);
        actions.addView(toggle,-1,-2);
        LinearLayout editor = a.column();
        actions.addView(editor,-1,-2);
        planPanel = editor;
        planToggle = toggle;
        toggle.setOnClickListener(v -> expandPlan(editor.getVisibility() != View.VISIBLE));
        saved = journal.foodPlan();
        selected = saved.trim().isEmpty() ? 0 : 1;
        input = a.input(editor, a.getString(R.string.food_input), saved, true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMinLines(3);
        input.setMaxLines(8);
        input.setHint(R.string.food_example);
        input.setSelection(input.length());
        commit = a.primary(a.getString(R.string.food_commit), () -> confirm(0));
        a.pair(editor, a.soft(a.getString(R.string.food_pick), () -> pick(null)), commit);
        notice = a.info(editor, "");
        preview = a.column();
        editor.addView(preview);
        a.pair(editor, a.soft(a.getString(R.string.food_help), this::help),
                a.soft(a.getString(R.string.food_clear), () -> {
                    if (input.length() > 0) a.confirm(a.getString(R.string.food_clear_confirm), () -> replace(""));
                }));
        recorded = a.column();
        a.content.addView(recorded);
        a.watch(input, text -> {
            if (saved.trim().isEmpty() && !text.trim().isEmpty()) selected = 1;
            handler.removeCallbacks(update);
            handler.postDelayed(update, 240);
        });
        expandPlan(!saved.trim().isEmpty());
        refresh();
    }

    private void expandPlan(boolean open) {
        planPanel.setVisibility(open ? View.VISIBLE : View.GONE);
        planToggle.setText((open ? "▾ " : "▸ ") + a.getString(R.string.tiles_plan));
        planToggle.setSelected(open);
    }

    private String n(double value) { return format.format(value); }
    private String grams(double value) { return n(value) + " g"; }
    private String kcal(double value) { return n(value) + " kcal"; }

    void flush() {
        if (quick != null) quick.flush();
        handler.removeCallbacks(update);
        String text = input.getText().toString();
        if (!saved.equals(text)) {
            journal.savePlan(text);
            saved = text;
        }
    }

    void close() { flush(); closed = true; }

    void refresh() {
        if (closed) return;
        index = new FoodPlan.Index(a.catalog);
        date = journal.today();
        JSONObject day = journal.day(date);
        today = FoodPlan.recorded(a.catalog, day);
        dateLabel.setText(a.getResources().getQuantityString(R.plurals.food_date, a.catalog.foods.size(), date, a.catalog.foods.size()));
        readInput();
        recorded.removeAllViews();
        LinearLayout list = a.card(recorded);
        a.title(list, a.getString(R.string.food_recorded));
        int count = 0;
        for (String id : Journal.keys(day)) {
            if (!a.catalog.foods.containsKey(id)) continue;
            JSONObject entry = Journal.view(day.optJSONObject(id));
            if (entry == null) continue;
            String first = Food.first(entry.optString("note"));
            Food.Portion portion = Food.read(first);
            String info = portion == null ? a.getString(R.string.food_check_note)
                    : grams(portion.grams) + " · " + kcal(energy(id, portion));
            String when = date;
            Button row = a.soft(a.editor.name(id) + "  ·  " + info + (first.isEmpty() ? "" : "\n" + first),
                    () -> a.editor.edit(id, when));
            row.setMaxLines(3);
            list.addView(row, -1, -2);
            a.pair(list, a.soft(a.getString(R.string.qf_reassign), () ->
                            TopicChoices.byTag(a, id, true, target -> FoodMove.ask(a, journal, when, id, target,
                                    Journal.version(day.optJSONObject(id))))),
                    a.soft(a.getString(R.string.qf_facts), () -> new TopicEditor(a, id).open()));
            a.gap(list, 5);
            count++;
        }
        if (count == 0) a.info(list, a.getString(R.string.food_none_today));
        if (a.catalog.foods.isEmpty()) list.addView(a.soft(a.getString(R.string.refresh_catalog), () -> a.sync(true, true)), -1, -2);
    }

    private double energy(String id, Food.Portion p) {
        return p.grams / 100 * index.catalog.foods.get(id).optDouble("kcal", 0);
    }

    private void readInput() {
        if (closed) return;
        flush();
        plan = new FoodPlan(saved, index);
        renderSummary();
        preview.removeAllViews();
        boolean ready = !plan.lines.isEmpty() && plan.invalid == 0;
        commit.setEnabled(ready);
        commit.setAlpha(ready ? 1f : .55f);
        notice.setTextColor(plan.invalid > 0 ? RED : SUB);
        if (!a.catalog.foodCatalog) notice.setText(R.string.food_upgrade);
        else if (a.catalog.foods.isEmpty()) notice.setText(R.string.food_no_topics);
        else if (plan.invalid > 0) notice.setText(a.getResources().getQuantityString(R.plurals.food_invalid, plan.invalid, plan.invalid));
        else notice.setText(R.string.food_local);
        showLines(0);
    }

    private void showLines(int offset) {
        int until = Math.min(offset + 32, plan.lines.size());
        for (int position = offset; position < until; position++) {
            FoodPlan.Line line = plan.lines.get(position);
            LinearLayout row = a.row();
            String name = line.id == null ? line.name : a.editor.name(line.id);
            String detail;
            if (line.ambiguous) detail = a.getString(R.string.food_multiple);
            else if (line.id == null) detail = a.getString(R.string.food_not_found);
            else if (line.portion == null) detail = a.getString(R.string.food_amount_error);
            else detail = grams(line.portion.grams) + " · " + kcal(energy(line.id, line.portion));
            TextView label = a.text(line.number + ". " + name + "\n" + detail, 14, line.valid() ? INK : RED, false);
            label.setMinHeight(a.dp(50));
            label.setGravity(Gravity.CENTER_VERTICAL);
            label.setOnClickListener(v -> change(line));
            a.grow(row, label);
            if (line.valid()) {
                Button one = a.soft("＋", () -> confirm(line.number));
                one.setContentDescription(a.getString(R.string.food_add_one, name));
                row.addView(one, a.dp(48), -2);
            } else row.addView(a.soft(a.getString(R.string.food_fix), () -> change(line)));
            preview.addView(row);
            a.gap(preview, 4);
        }
        if (until < plan.lines.size()) {
            Button more = a.soft(a.getString(R.string.more), () -> {});
            more.setOnClickListener(v -> { preview.removeView(v); showLines(until); });
            preview.addView(more);
        }
    }

    private void change(FoodPlan.Line line) {
        if (line.id == null) pick(line);
        else portion(line.id, line);
    }

    private void renderSummary() {
        summary.removeAllViews();
        breakdown.removeAllViews();
        Food.Totals[] data = {today, plan.totals, today.plus(plan.totals)};
        int[] sections = {R.string.tab_today, R.string.food_plan, R.string.food_combined};
        for (int i = 0; i < data.length; i++) {
            int tab = i;
            if (i > 0) a.gap(summary, 4);
            Button b = a.button(a.getString(sections[i]) + "\n" + kcal(data[i].energy()),
                    i == selected ? DEEP : LIGHT, i == selected ? PAPER : GREEN,
                    () -> { selected = tab; if (tab==1) expandPlan(true); renderSummary(); });
            b.setTextSize(13);
            b.setSelected(i == selected);
            a.grow(summary, b);
        }
        Food.Totals t = data[selected];
        LinearLayout bar = a.row(), values = a.row();
        for (int i = 0; i < MACROS.length; i++) {
            int macro = MACROS[i];
            double percent = t.percent(macro);
            if (percent > 0) {
                View part = new View(a);
                part.setBackgroundColor(COLORS[i]);
                bar.addView(part, new LinearLayout.LayoutParams(0, a.dp(7), (float) percent));
            }
            TextView value = a.text(a.getString(LABELS[macro]) + "\n" + grams(t.values[macro]) + "\n" + n(percent) + "%",
                    13, COLORS[i], true);
            value.setGravity(Gravity.CENTER);
            a.grow(values, value);
        }
        a.gap(breakdown, 10);
        breakdown.addView(bar);
        a.gap(breakdown, 5);
        breakdown.addView(values);
        if (t.missing > 0) a.info(breakdown, a.getResources().getQuantityString(R.plurals.food_omitted, t.missing, t.missing)).setTextColor(RED);
        if (plan.invalid > 0 && selected != 0) a.info(breakdown, a.getString(R.string.food_partial)).setTextColor(RED);
        a.gap(breakdown, 6);
        int title = sections[selected];
        breakdown.addView(a.soft(grams(t.grams) + "  ·  " + a.getString(R.string.food_details), () -> details(title, t)), -1, -2);
    }

    private void details(int title, Food.Totals t) {
        LinearLayout body = a.inset(18);
        a.title(body, grams(t.grams) + "  ·  " + kcal(t.energy()));
        for (int i = 1; i < LABELS.length; i++) {
            LinearLayout row = a.row();
            a.grow(row, a.text(a.getString(LABELS[i]), 15, INK, false));
            row.addView(a.text(grams(t.values[i]), 15, GREEN, true));
            body.addView(row);
            a.gap(body, 6);
        }
        a.info(body, a.getString(R.string.food_ratio_tip));
        if (!t.mealGrams.isEmpty()) a.title(body, a.getString(R.string.food_meals));
        for (var meal : t.mealGrams.entrySet()) {
            String key = meal.getKey();
            String label = "z".equals(key) ? a.getString(R.string.food_unassigned) : key;
            if (a.catalog.mealLabels != null) label = a.catalog.mealLabels.optString(key, label);
            a.info(body, label + "  ·  " + grams(meal.getValue()) + "  ·  " + kcal(t.mealEnergy.get(key)));
        }
        a.dialog(a.getString(title), body, null, null);
    }

    private java.util.Map<String,String> foodNames() {
        var names = new java.util.LinkedHashMap<String,String>();
        for (String id : a.catalog.foods.keySet()) names.put(id,a.editor.name(id));
        return names;
    }

    private void todayPicker() {
        var picker = new ChoiceTiles(a);
        picker.show(a.getString(R.string.tiles_food_today),foodNames(),"",
                id -> {
                    if (closed || a.journal != journal || !a.catalog.foods.containsKey(id)) {
                        a.toast(a.getString(R.string.food_changed));
                        return;
                    }
                    ValueDialog.open(a,id,() -> {
                        selected = 0;
                        a.toast(a.getString(R.string.tiles_logged));
                    });
                }, a.catalog.foodCatalog && !a.catalog.unavailable ? this::newFood : null,true);
    }

    private void newFood(String initial) {
        String when = journal.today();
        var panel = a.inset(12);
        var name = a.input(panel,a.getString(R.string.tiles_food_name),initial,false);
        name.setTextSize(20);
        a.info(panel,a.getString(R.string.tiles_food_hint));
        var amount = a.input(panel,a.getString(R.string.food_amount),"",false);
        AmountPad.add(a,panel,amount,true);
        var dialog = a.dialog(a.getString(R.string.tiles_new_food),panel,a.getString(R.string.save),d -> {
            if (closed || a.journal != journal) throw Issue.EDIT_CHANGED.state();
            journal.createFood(when,name.getText().toString(),amount.getText().toString());
            d.dismiss();
            a.catalog = new Catalog(journal.catalog());
            selected = 0;
            a.changed();
        });
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextSize(20);
    }

    private void pick(FoodPlan.Line line) {
        new ChoiceTiles(a).show(a.getString(R.string.food_to_plan),foodNames(),line == null ? "" : line.name,
                id -> portion(id,line),null);
    }

    private void portion(String id, FoodPlan.Line line) {
        portion(id, line, line == null ? FoodSteps.serving(index.catalog.foods.get(id)) : line.amount);
    }

    private void portion(String id, FoodPlan.Line line, String initial) {
        if (!index.catalog.foods.containsKey(id)) { a.toast(a.getString(R.string.food_changed)); return; }
        LinearLayout body = a.inset(16);
        EditText amount = a.input(body, a.getString(R.string.food_amount), initial, false);
        amount.setSelection(amount.length());
        AmountPad.add(a, body, amount, true);
        FoodSteps.add(a, body, amount, index.catalog.foods.get(id));
        amount.setHint("100   ·   a40+b50   ·   b2x30");
        TextView result = a.info(body, "");
        java.util.function.Consumer<String> calculate = value -> {
            var p = Food.input(value);
            if (index.catalog.foods.containsKey(id))
                result.setText(p == null ? "" : grams(p.grams) + " · " + kcal(energy(id, p)));
        };
        a.watch(amount, calculate);
        calculate.accept(amount.getText().toString());
        var related = ChoiceTiles.related(a);
        var edit = a.soft(a.getString(R.string.qf_facts), () -> {});
        body.addView(related,-1,-2);
        body.addView(edit,-1,-2);
        var dialog = a.dialog(a.editor.name(id), body, a.getString(R.string.food_to_plan), d -> {
            var value = Food.input(amount.getText().toString());
            if (value == null) throw Issue.FOOD_AMOUNT.invalid();
            if (!index.catalog.foods.containsKey(id) || closed) throw Issue.FOOD_CHANGED.state();
            String row = index.title(id) + " " + value.expression;
            String text = input.getText().toString();
            if (line == null) replace(text + (text.trim().isEmpty() || text.endsWith("\n") ? "" : "\n") + row);
            else {
                if (!plan.raw.equals(text)) throw Issue.FOOD_CHANGED.state();
                replace(plan.replace(line.number, row));
            }
            d.dismiss();
        });
        related.setOnClickListener(v -> TopicChoices.byTag(a, id, true, choice -> {
            dialog.dismiss();
            portion(choice, line, amount.getText().toString());
        }));
        edit.setOnClickListener(v -> new TopicEditor(a, id).open());
    }

    private void replace(String text) {
        input.setText(text);
        input.setSelection(text.length());
        selected = text.isEmpty() ? 0 : 1;
        expandPlan(true);
        readInput();
    }

    private void confirm(int number) {
        if (!plan.raw.equals(input.getText().toString())) {
            readInput();
            if (number != 0 || plan.invalid > 0 || plan.lines.isEmpty()) return;
        }
        FoodPlan requested = plan;
        String target = date;
        int count = requested.portions(number).size();
        String description = a.getResources().getQuantityString(R.plurals.food_confirm, count, target, count);
        a.confirm(description, () -> {
            try {
                if (closed || !requested.raw.equals(input.getText().toString())) throw Issue.FOOD_CHANGED.state();
                journal.recordFood(target, requested, number);
                saved = journal.foodPlan();
                input.setText(saved);
                input.setSelection(saved.length());
                selected = 0;
                a.changed();
            } catch (IllegalArgumentException | IllegalStateException problem) {
                a.toast(a.message(problem));
                refresh();
            }
        });
    }

    private void help() {
        LinearLayout body = a.inset(16);
        a.info(body, a.getString(R.string.food_instructions, a.getString(R.string.food_example)));
        a.dialog(a.getString(R.string.food_help), body, null, null);
    }
}
