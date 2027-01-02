package com.turkerozturk.dtt.mobile;

import android.widget.Button;
import android.widget.EditText;

import static com.turkerozturk.dtt.mobile.Json.*;
import static com.turkerozturk.dtt.mobile.Screen.*;

final class ValueDialog {
    static void open(MainActivity a, String id, Runnable saved) {
        open(a,id,saved,null,"");
    }

    static void draft(MainActivity a, String id, EditText note) {
        open(a,id,() -> {},note,"");
    }

    private static void open(MainActivity a, String id, Runnable saved, EditText draft, String initial) {
        var journal = a.journal;
        String date = journal.today();
        var slot = journal.day(date).optJSONObject(id);
        var current = Journal.view(slot);
        String note = draft != null ? draft.getText().toString() : current == null ? "" : current.optString("note");
        String first = Food.first(note);
        var facts = a.catalog.foods.get(id);
        boolean food = draft == null && facts != null;
        boolean number = !food && EntryNumber.numeric(first);
        var body = a.inset(12);
        if (!first.isEmpty()) a.info(body, a.getString(R.string.amount_previous,first)).setMaxLines(3);
        EntryNumber.Mode[] mode = {EntryNumber.Mode.SET};
        var modes = a.row();
        if (number) body.addView(modes,-1,-2);
        var field = a.input(body,a.getString(food ? R.string.food_extra : R.string.amount_label),initial,false);
        var preview = a.text("",18,GREEN,true);
        body.addView(preview);
        var related = food ? ChoiceTiles.related(a) : null;
        if (food) {
            body.addView(related,-1,-2);
            a.gap(body,6);
        }
        AmountPad.add(a,body,field,food);
        if (food) FoodSteps.add(a,body,field,facts);
        a.info(body,a.getString(draft == null ? R.string.amount_hint : R.string.amount_draft));
        Runnable refresh = () -> {
            String text = field.getText().toString().trim();
            String next = "";
            if (food) {
                var p = Food.input(text);
                if (p != null) {
                    var total = Food.read(Food.append(note,p.expression));
                    if (total != null) {
                        double kcal = total.grams * facts.optDouble("kcal",0)/100;
                        next = String.format(a.getResources().getConfiguration().getLocales().get(0),
                                "%.2f g · %.1f kcal",total.grams,kcal);
                    }
                }
            } else if (!text.isEmpty()) {
                try { next = Food.first(EntryNumber.apply(note,text,mode[0])); }
                catch (IllegalArgumentException ignored) { /* A partial number is normal while typing. */ }
            }
            preview.setText(next.isEmpty() ? "" : "→ "+next);
        };
        if (number) {
            int[] labels = {R.string.amount_set,R.string.amount_plus,R.string.amount_minus};
            for (var m : EntryNumber.Mode.values()) {
                Button b = a.soft(a.getString(labels[m.ordinal()]),() -> {});
                b.setTextSize(18);
                b.setOnClickListener(v -> {
                    mode[0] = m;
                    for (int i=0; i<modes.getChildCount(); i++) {
                        var item = (Button)modes.getChildAt(i);
                        boolean active = item == v;
                        item.setSelected(active);
                        item.setTextColor(active ? PAPER : INK);
                        item.setBackground(a.shape(active ? DEEP : LIGHT,10));
                    }
                    refresh.run();
                });
                a.grow(modes,b);
            }
            modes.getChildAt(0).performClick();
        }
        a.watch(field,ignored -> refresh.run());
        refresh.run();
        var dialog = a.dialog(a.editor.name(id),body,a.getString(draft == null ? R.string.save : R.string.amount_apply),d -> {
            String text = field.getText().toString().trim();
            if (draft != null) {
                if (!note.equals(draft.getText().toString())) throw Issue.EDIT_CHANGED.state();
                draft.setText(EntryNumber.apply(note,text,mode[0]));
                draft.setSelection(Food.first(draft.getText().toString()).length());
                d.dismiss();
                return;
            }
            if (journal != a.journal || !date.equals(journal.today()) || !journal.profile.equals(Journal.active(a.vault))
                    || !a.catalog.topics.containsKey(id) || food != a.catalog.foods.containsKey(id))
                throw Issue.EDIT_CHANGED.state();
            if (slot != null && (slot.has("conflict") || slot.has("rejected"))) throw Issue.CONFLICT.state();
            if (food) {
                var p = Food.input(text);
                if (p == null) throw Issue.FOOD_AMOUNT.invalid();
                Food.check(note,p.expression);
                journal.edit(date,id,Journal.version(slot),obj("kind","FOOD","note",p.expression));
            } else {
                String updated = EntryNumber.apply(note,text,mode[0]);
                var edit = obj("kind","SET","note",updated);
                if (current == null) set(edit,"status",1);
                if (!updated.equals(note)) journal.edit(date,id,Journal.version(slot),edit);
            }
            d.dismiss();
            saved.run();
            a.changed();
        });
        if (food) related.setOnClickListener(v -> TopicChoices.byTag(a,id,true,choice -> {
            dialog.dismiss();
            open(a,choice,saved,null,field.getText().toString());
        }));
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextSize(20);
    }
}
