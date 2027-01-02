package com.turkerozturk.dtt.mobile;

import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;

import static com.turkerozturk.dtt.mobile.Screen.*;

/** The OS keyboard remains available by tapping the value, e.g. for other meal letters. */
final class AmountPad {
    static void add(MainActivity a, LinearLayout panel, EditText field, boolean food) {
        field.setTextSize(Math.max(28,ChoiceTiles.size(a)));
        field.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        field.setTypeface(Typeface.DEFAULT_BOLD);
        field.setMinHeight(a.dp(56));
        if (field.length() > 0) field.selectAll();
        String decimal = java.text.DecimalFormatSymbols.getInstance(
                a.getResources().getConfiguration().getLocales().get(0)).getDecimalSeparator() == ',' ? "," : ".";
        String[][] rows = {{"7","8","9","⌫"},{"4","5","6","C"},{"1","2","3",food ? "+" : "±"},
                {decimal,"0","00",food ? "×" : "000"}};
        for (String[] labels : rows) row(a,panel,field,labels);
        if (food) row(a,panel,field,new String[]{"a","b","c","d"});
    }

    private static void row(MainActivity a, LinearLayout panel, EditText field, String[] labels) {
        var row = a.row();
        panel.addView(row,-1,-2);
        a.gap(panel,4);
        for (int i=0; i<labels.length; i++) {
            String key = labels[i];
            if (i>0) a.gap(row,4);
            boolean action = i==3 && !key.equals("000") && !key.equals("d");
            var button = a.button(key, action ? DEEP : LIGHT, action ? PAPER : INK, () -> press(field,key));
            button.setTextSize(Math.max(24,ChoiceTiles.size(a)));
            button.setTypeface(Typeface.DEFAULT_BOLD);
            if (key.equals("C")) button.setContentDescription(a.getString(R.string.amount_clear));
            if (key.equals("⌫")) button.setContentDescription(a.getString(R.string.amount_erase));
            a.grow(row,button);
        }
    }

    private static void press(EditText field, String key) {
        var text = field.getText();
        int start = Math.max(0, Math.min(field.getSelectionStart(), field.getSelectionEnd()));
        int end = Math.max(start, Math.max(field.getSelectionStart(), field.getSelectionEnd()));
        switch (key) {
            case "C" -> text.clear();
            case "⌫" -> {
                if (start == end && start > 0) start = Character.offsetByCodePoints(text,start,-1);
                text.delete(start,end);
            }
            case "±" -> {
                if (text.length() > 0 && text.charAt(0)=='-') text.delete(0,1);
                else text.insert(0,"-");
                field.setSelection(field.length());
                return;
            }
            default -> {
                text.replace(start,end,key.equals("×") ? "x" : key);
                start += key.length();
            }
        }
        field.setSelection(Math.min(start,field.length()));
    }
}
