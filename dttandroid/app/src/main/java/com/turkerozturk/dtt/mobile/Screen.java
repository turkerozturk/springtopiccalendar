package com.turkerozturk.dtt.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

abstract class Screen extends Activity {
    static final int INK = 0xff142f32, SUB = 0xff456164, DEEP = 0xff103a38, GREEN = 0xff006b5c,
            LIGHT = 0xffdbefea, PAPER = 0xffffffff, RED = 0xff9c352f, AMBER = 0xffffd68a,
            CANVAS = 0xfff2f6f5;
    LinearLayout root;
    Vault vault;

    @Override protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(AppLanguage.wrap(base));
    }

    String message(Exception e) { return Issue.message(this, e); }

    String stamp(long ms) {
        return ms <= 0 ? getString(R.string.never_synced) : Times.stamp(ms, getString(R.string.stamp_pattern),
                getResources().getConfiguration().getLocales().get(0));
    }

    boolean allowScreenshots() {
        return getSharedPreferences("display", 0).getBoolean("allowScreenshots", false);
    }

    void capturePolicy(android.view.Window window) {
        if (allowScreenshots()) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    void showDialog(android.app.Dialog dialog) {
        capturePolicy(dialog.getWindow());
        dialog.show();
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        capturePolicy(getWindow());
        vault = DeviceVault.open(this);
        root = column();
        root.setBackgroundColor(DEEP);
        fitSystemBars(root);
        setContentView(root);
    }

    void fitSystemBars(View root) {
        if (Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets i = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.ime() | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(i.left, i.top, i.right, i.bottom);
                return android.view.WindowInsets.CONSUMED;
            });
        }
    }

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }
    LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }
    LinearLayout inset(int n) {
        LinearLayout l = column();
        l.setPadding(dp(n), dp(n), dp(n), dp(n));
        return l;
    }
    void grow(LinearLayout parent, View child) {
        boolean vertical = parent.getOrientation() == LinearLayout.VERTICAL;
        parent.addView(child, new LinearLayout.LayoutParams(vertical ? -1 : 0, vertical ? 0 : -2, 1));
    }
    void gap(LinearLayout parent, int n) { parent.addView(new View(this), dp(n), dp(n)); }
    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }
    LinearLayout card(LinearLayout parent) {
        LinearLayout panel = inset(14);
        panel.setBackground(shape(PAPER, 16));
        parent.addView(panel, -1, -2);
        gap(parent, 10);
        return panel;
    }
    TextView text(String label, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setLineSpacing(dp(2), 1);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }
    TextView title(LinearLayout parent, String value) {
        TextView v = text(value, 19, INK, true);
        parent.addView(v);
        return v;
    }
    TextView info(LinearLayout parent, String label) {
        TextView v = text(label, 14, SUB, false);
        v.setPadding(0, dp(4), 0, dp(6));
        parent.addView(v);
        return v;
    }
    Button button(String label, int bg, int fg, Runnable action) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(label);
        b.setTextSize(14);
        b.setTextColor(fg);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(7), dp(6), dp(7), dp(6));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x26000000), shape(bg, 12), null));
        b.setOnClickListener(v -> action.run());
        return b;
    }
    Button primary(String label, Runnable action) { return button(label, GREEN, PAPER, action); }
    Button soft(String label, Runnable action) { return button(label, LIGHT, GREEN, action); }
    void pair(LinearLayout parent, View a, View b) {
        LinearLayout buttons = row();
        grow(buttons, a);
        gap(buttons, 8);
        grow(buttons, b);
        parent.addView(buttons);
    }
    EditText input(LinearLayout parent, String label, String value, boolean multiline) {
        TextView caption = text(label, 13, SUB, true);
        parent.addView(caption);
        EditText e = new EditText(this);
        e.setId(View.generateViewId());
        caption.setLabelFor(e.getId());
        e.setSaveEnabled(false);
        e.setSingleLine(!multiline);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setTextSize(16);
        e.setTextColor(INK);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setMinHeight(dp(multiline ? 116 : 48));
        e.setText(value);
        parent.addView(e, -1, -2);
        gap(parent, 5);
        return e;
    }
    CheckBox check(LinearLayout parent, String label, boolean on) {
        CheckBox c = new CheckBox(this);
        c.setText(label);
        c.setTextColor(INK);
        c.setChecked(on);
        c.setMinHeight(dp(48));
        parent.addView(c);
        return c;
    }
    void watch(EditText input, Consumer<String> listener) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) { listener.accept(s.toString()); }
            public void afterTextChanged(Editable s) {}
        });
    }
    ScrollView scroll(View child) {
        ScrollView scroll = new ScrollView(this);
        scroll.addView(child, -1, -2);
        return scroll;
    }
    AlertDialog dialog(String title, View body, String positive, Consumer<AlertDialog> action) {
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(title).setView(scroll(body))
                .setNegativeButton(getString(R.string.close), null);
        if (positive != null) builder.setPositiveButton(positive, null);
        AlertDialog dialog = builder.create();
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        showDialog(dialog);
        if (positive != null) dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
            try { action.accept(dialog); }
            catch (IllegalArgumentException | IllegalStateException invalid) { toast(message(invalid)); }
        });
        return dialog;
    }
    void confirm(String message, Runnable yes) {
        showDialog(new AlertDialog.Builder(this).setMessage(message).setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(getString(R.string.confirm), (d, w) -> yes.run()).create());
    }
    void toast(String label) { Toast.makeText(this, label, Toast.LENGTH_LONG).show(); }
}
