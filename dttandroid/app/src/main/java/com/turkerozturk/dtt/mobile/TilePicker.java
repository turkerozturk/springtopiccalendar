package com.turkerozturk.dtt.mobile;

import android.app.Dialog;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.function.Consumer;

import static com.turkerozturk.dtt.mobile.Screen.*;

/** A full-window picker with a fixed search field and an independently scrolling board. */
final class TilePicker extends Dialog {
    final LinearLayout panel;
    final EditText search;
    private final LinearLayout page;
    private final MainActivity a;

    TilePicker(MainActivity a, int font, String title, String initial, Consumer<String> create) {
        super(a, R.style.AppTheme);
        this.a = a;
        setTitle(title);
        page = a.column();
        page.setBackgroundColor(CANVAS);
        page.setFocusableInTouchMode(true);
        a.fitSystemBars(page);
        var header = a.row();
        header.setBackgroundColor(DEEP);
        header.setPadding(0,a.dp(3),a.dp(6),a.dp(3));
        page.addView(header,-1,-2);
        var back = a.button("‹",DEEP,PAPER,this::dismiss);
        back.setTextSize(26);
        back.setContentDescription(a.getString(R.string.close));
        header.addView(back,a.dp(48),-2);
        var heading = a.text(title,18,PAPER,true);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setTooltipText(title);
        a.grow(header,heading);

        var filter = a.row();
        filter.setPadding(a.dp(6),a.dp(3),a.dp(6),0);
        page.addView(filter,-1,-2);
        search = new EditText(a);
        search.setSingleLine();
        search.setHint(R.string.tiles_search);
        search.setTextSize(font);
        search.setTextColor(INK);
        search.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.setSaveEnabled(false);
        search.setMinHeight(a.dp(48));
        search.setSelectAllOnFocus(true);
        search.setText(initial);
        search.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        search.setOnEditorActionListener((field,action,event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            finishSearch();
            return true;
        });
        a.grow(filter,search);
        if (create != null) {
            var add = a.soft(a.getString(R.string.tiles_add),() -> {
                String name = search.getText().toString().trim();
                finishSearch();
                dismiss();
                create.accept(name);
            });
            add.setTextSize(18);
            add.setContentDescription(a.getString(R.string.tiles_new_food));
            add.setTooltipText(a.getString(R.string.tiles_new_food));
            header.addView(add);
        }
        var clear = a.soft("×",() -> {
            search.setText("");
            finishSearch();
        });
        clear.setTextSize(22);
        clear.setContentDescription(a.getString(R.string.tiles_clear));
        filter.addView(clear,a.dp(48),a.dp(48));

        panel = a.inset(6);
        var scroll = a.scroll(panel);
        a.grow(page,scroll);
        a.watch(search,ignored -> scroll.scrollTo(0,0));
        setContentView(page);
        getWindow().setLayout(-1,-1);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        page.requestFocus();
    }

    void finishSearch() {
        if (!search.hasFocus()) return;
        a.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
        page.requestFocus();
    }
}
