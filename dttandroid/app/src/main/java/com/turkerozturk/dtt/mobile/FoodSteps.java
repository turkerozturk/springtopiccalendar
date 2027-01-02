package com.turkerozturk.dtt.mobile;

import android.widget.EditText;
import android.widget.LinearLayout;
import org.json.JSONObject;
import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Change the number at the caret without evaluating or rewriting other meals. */
final class FoodSteps {
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+");

    static String serving(JSONObject facts) {
        double grams = facts == null ? 0 : facts.optDouble("defaultGrams", 0);
        return grams > 0 && Double.isFinite(grams) ? BigDecimal.valueOf(grams).stripTrailingZeros().toPlainString() : "";
    }

    static String adjust(String raw, int cursor, String step) {
        var numbers = NUMBER.matcher(raw);
        int start = -1, end = -1;
        while (numbers.find()) {
            start = numbers.start();
            end = numbers.end();
            if (end >= cursor) break;
        }
        boolean empty = raw.trim().isEmpty();
        if (!empty && start < 0) throw Issue.FOOD_AMOUNT.invalid();
        String token = empty ? "0" : raw.substring(start, end);
        String result = new BigDecimal(token.replace(',', '.')).add(new BigDecimal(step))
                .max(BigDecimal.ZERO).stripTrailingZeros().toPlainString();
        if (token.contains(",")) result = result.replace('.', ',');
        return empty ? result : raw.substring(0, start) + result + raw.substring(end);
    }

    static void add(MainActivity a, LinearLayout panel, EditText field, JSONObject facts) {
        String portion = serving(facts);
        if (!portion.isEmpty()) panel.addView(a.soft(a.getString(R.string.qf_default) + " · " + portion, () -> {
            field.setText(portion);
            field.setSelection(field.length());
        }), -1, -2);
        for (String sign : new String[]{"+", "-"}) {
            var row = a.row();
            for (String step : new String[]{"0.01", "0.1", "1", "10", "100"}) {
                var button = a.soft(sign + step, () -> {
                    String old = field.getText().toString();
                    int cursor = field.getSelectionStart();
                    try {
                        String next = adjust(old, cursor, sign + step);
                        field.setText(next);
                        field.setSelection(Math.max(0, Math.min(next.length(),
                                cursor <= 0 ? (old.isEmpty() ? next.length() : 0) : cursor + next.length() - old.length())));
                    } catch (IllegalArgumentException invalid) { a.toast(a.getString(R.string.food_amount_error)); }
                });
                button.setPadding(0, 0, 0, 0);
                button.setTextSize(13);
                a.grow(row, button);
            }
            panel.addView(row);
        }
    }

    static void compact(MainActivity a, LinearLayout panel, EditText field, String label) {
        int index = panel.indexOfChild(field);
        panel.removeView(field);
        var row = a.row();
        a.grow(row, field);
        var button = a.soft("±", () -> {
            var body = a.inset(16);
            EditText number = a.input(body, label, field.getText().toString(), false);
            number.setSelection(number.length());
            AmountPad.add(a,body,number,false);
            add(a, body, number, null);
            a.dialog(label, body, a.getString(R.string.save), dialog -> {
                field.setText(number.getText());
                dialog.dismiss();
            });
        });
        button.setContentDescription("± " + label);
        row.addView(button, a.dp(52), -2);
        panel.addView(row, index);
    }
}
