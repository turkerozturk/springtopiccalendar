package com.turkerozturk.dtt.mobile;

import android.graphics.Color;
import android.text.InputFilter;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;

import java.util.Locale;
import java.util.function.Consumer;

import static com.turkerozturk.dtt.mobile.Screen.*;

final class FavoriteSettings {
    private final MainActivity a;
    private final Favorites board;
    private final String page;
    private final Consumer<Favorites> save;

    FavoriteSettings(MainActivity a, Favorites board, String page, Consumer<Favorites> save) {
        this.a = a;
        this.board = board;
        this.page = page;
        this.save = save;
    }

    private Spinner choice(LinearLayout panel, int label, int selected, String... values) {
        var caption = a.info(panel, a.getString(label));
        Spinner spinner = new Spinner(a);
        spinner.setId(View.generateViewId());
        caption.setLabelFor(spinner.getId());
        spinner.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_spinner_dropdown_item, values));
        spinner.setSelection(selected);
        panel.addView(spinner, -1, a.dp(52));
        return spinner;
    }

    private String[] numbers(int first, int last, String suffix) {
        String[] values = new String[last - first + 1];
        for (int n = first; n <= last; n++) values[n - first] = n + suffix;
        return values;
    }

    void settings() {
        LinearLayout panel = a.inset(16);
        LinearLayout left = a.column(), right = a.column();
        Spinner columns = choice(left, R.string.fav_columns, board.columns - 1, numbers(1, Favorites.MAX_SPAN, ""));
        Spinner font = choice(right, R.string.fav_font, board.font - 14, numbers(14, 32, " sp"));
        a.pair(panel, left, right);
        panel.addView(a.soft(a.getString(R.string.tiles_settings), () -> ChoiceTiles.settings(a)),-1,-2);
        Spinner order = choice(panel, R.string.fav_order, board.order, a.getString(R.string.fav_added),
                a.getString(R.string.fav_alpha), a.getString(R.string.fav_manual));
        a.info(panel, a.getString(R.string.fav_order_help));
        CheckBox icons = a.check(panel, a.getString(R.string.fav_icons), board.icons);
        EditText color = palette(panel, R.string.fav_background, board.background);
        a.info(panel, a.getString(R.string.fav_local));
        Button export = a.soft(a.getString(R.string.layout_export), () -> {});
        Button restore = a.soft(a.getString(R.string.layout_restore), () -> {});
        a.pair(panel, export, restore);
        a.info(panel, a.getString(R.string.layout_hint));
        a.info(panel, a.getString(R.string.r_plain));
        var form = a.dialog(a.getString(R.string.fav_settings), panel, a.getString(R.string.save), dialog -> {
            board.background = readColor(color);
            board.columns = 1 + columns.getSelectedItemPosition();
            board.font = 14 + font.getSelectedItemPosition();
            board.order = order.getSelectedItemPosition();
            board.icons = icons.isChecked();
            save.accept(board);
            dialog.dismiss();
        });
        export.setOnClickListener(v -> { form.dismiss(); a.layouts.choose(true,page); });
        restore.setOnClickListener(v -> { form.dismiss(); a.layouts.choose(false,page); });
    }

    void edit(Favorites.Tile tile) {
        LinearLayout panel = a.inset(16);
        String name = a.editor.name(tile.id);
        a.title(panel, name);
        if (!a.catalog.topics.containsKey(tile.id)) a.info(panel, a.getString(R.string.fav_missing)).setTextColor(RED);
        EditText label = a.input(panel, a.getString(R.string.fav_label), tile.label, false);
        label.setHint(name);
        label.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        LinearLayout left = a.column(), right = a.column();
        String[] widths = numbers(0, Favorites.MAX_SPAN, ""), heights = widths.clone();
        widths[0] = a.getString(R.string.fav_row);
        heights[0] = a.getString(R.string.fav_height_all);
        Spinner width = choice(left, R.string.fav_width, tile.width, widths);
        Spinner height = choice(right, R.string.fav_height, tile.height, heights);
        a.pair(panel, left, right);
        a.info(panel, a.getString(R.string.fav_size_help));
        CheckBox icon = a.check(panel, a.getString(R.string.fav_icon), tile.icon);
        EditText symbol = a.input(panel, a.getString(R.string.fav_symbol), tile.symbol, false);
        symbol.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        symbol.setHint(a.getString(R.string.fav_automatic));
        for (String[] set : new String[][]{{"☕","🍎","🏃","🎮","📖"}, {"💧","🔋","💊","🏠","💤"}}) {
            LinearLayout row = a.row();
            for (String glyph : set) {
                Button b = a.button(glyph, PAPER, INK, () -> {
                    symbol.setText(glyph);
                    icon.setChecked(true);
                });
                b.setTextSize(22);
                a.grow(row, b);
            }
            panel.addView(row);
        }
        if (!board.icons) a.info(panel, a.getString(R.string.fav_icons_off));
        EditText color = palette(panel, R.string.fav_color, tile.color);
        a.gap(panel, 16);
        Button remove = a.button(a.getString(R.string.fav_remove), 0xffffece9, RED, () -> {});
        panel.addView(remove, -1, -2);
        var form = a.dialog(a.getString(R.string.fav_edit), panel, a.getString(R.string.save), dialog -> {
            tile.color = readColor(color);
            tile.label = label.getText().toString().trim();
            tile.width = width.getSelectedItemPosition();
            tile.height = height.getSelectedItemPosition();
            tile.icon = icon.isChecked();
            tile.symbol = symbol.getText().toString().trim();
            save.accept(board);
            dialog.dismiss();
        });
        remove.setOnClickListener(v -> a.confirm(a.getString(R.string.fav_question, name), () -> {
            try {
                board.remove(tile.id);
                save.accept(board);
                form.dismiss();
            } catch (IllegalStateException e) { a.toast(a.message(e)); }
        }));
    }

    private static String hex(int color) { return String.format(Locale.ROOT, "#%06X", color & 0xffffff); }

    private EditText palette(LinearLayout panel, int label, int current) {
        EditText code = a.input(panel, a.getString(label), hex(current), false);
        Button[] colors = new Button[Favorites.COLORS.length];
        LinearLayout row = a.row();
        for (int i = 0; i < colors.length; i++) {
            if (i % 4 == 0) {
                row = a.row();
                a.gap(panel, 4);
                panel.addView(row);
            } else a.gap(row, 4);
            int color = Favorites.COLORS[i];
            String value = hex(color);
            Button b = a.button("", color, FavoriteGrid.ink(color), () -> code.setText(value));
            b.setContentDescription(value);
            b.setTextSize(20);
            b.setElevation(a.dp(2));
            colors[i] = b;
            a.grow(row, b);
        }
        Consumer<String> mark = input -> {
            String value = input.trim();
            for (var button : colors) {
                boolean selected = value.equalsIgnoreCase(button.getContentDescription().toString());
                button.setSelected(selected);
                button.setText(selected ? "✓" : "");
            }
            if (value.matches("#[a-fA-F0-9]{6}")) {
                int color = Color.parseColor(value);
                code.setBackground(a.shape(color, 6));
                code.setPadding(a.dp(10), 0, a.dp(10), 0);
                code.setTextColor(FavoriteGrid.ink(color));
            }
        };
        a.watch(code, mark);
        mark.accept(hex(current));
        return code;
    }

    private int readColor(EditText code) {
        String value = code.getText().toString().trim();
        if (!value.matches("#[a-fA-F0-9]{6}")) {
            code.requestFocus();
            throw new IllegalArgumentException(a.getString(R.string.fav_color_invalid));
        }
        return Color.parseColor(value);
    }
}
