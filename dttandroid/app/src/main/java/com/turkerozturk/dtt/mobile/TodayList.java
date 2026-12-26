package com.turkerozturk.dtt.mobile;

import android.text.TextUtils;
import android.widget.Button;
import android.widget.LinearLayout;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static com.turkerozturk.dtt.mobile.Screen.*;

/** Bounded view count even when the catalog has several thousand topics. */
final class TodayList {
    private final MainActivity a;
    private final JSONObject day;
    private final String date;
    private final boolean grid;
    private final LinearLayout rows;
    private final List<String> ids = new ArrayList<>();
    private final List<String> visible = new ArrayList<>();
    private int shown;
    private String query = "";

    TodayList(MainActivity a, JSONObject day, String date, boolean grid) {
        this.a = a;
        this.day = day;
        this.date = date;
        this.grid = grid;
        if (grid) {
            ids.addAll(a.catalog.topics.keySet());
            if (!a.journal.filters().optBoolean("food", true)) ids.removeAll(a.catalog.foods.keySet());
            var prefs = a.getSharedPreferences("display", 0);
            var sort = a.check(a.content, a.getString(R.string.sort_alpha), prefs.getBoolean("gridAlpha", false));
            sort.setOnCheckedChangeListener((v, checked) -> {
                prefs.edit().putBoolean("gridAlpha", checked).apply();
                sort(checked);
                render(query);
            });
            sort(sort.isChecked());
        } else {
            for (String id : Journal.keys(day)) if (Journal.view(day.optJSONObject(id)) != null) ids.add(id);
        }
        rows = a.column();
        a.content.addView(rows);
    }

    private void sort(boolean alpha) {
        if (alpha) {
            var collator = java.text.Collator.getInstance(a.getResources().getConfiguration().getLocales().get(0));
            ids.sort((x, y) -> collator.compare(a.editor.name(x), a.editor.name(y)));
        } else {
            ids.sort(Comparator.comparingLong((String id) -> id.startsWith("-") ? Long.MAX_VALUE : Long.parseLong(id)).reversed());
        }
    }

    void render(String value) {
        query = value;
        String[] terms = Catalog.fold(value.trim()).split("\\s+");
        visible.clear();
        for (String id : ids) {
            Catalog.Topic t = a.catalog.topics.get(id);
            if (Catalog.matches(t == null ? "#" + id : t.titleKey, terms)) visible.add(id);
        }
        rows.removeAllViews();
        if (visible.isEmpty() && !ids.isEmpty()) a.info(rows, a.getString(R.string.found, 0));
        shown = 0;
        more();
    }

    private void more() {
        int stop = Math.min(visible.size(), shown + (grid ? 60 : 25));
        while (shown < stop) {
            if (!grid) {
                String id = visible.get(shown++);
                JSONObject slot = day.optJSONObject(id);
                a.editor.row(rows, date, id, slot, Journal.view(slot));
                continue;
            }
            LinearLayout line = a.row();
            for (int col = 0; col < 5; col++) {
                if (col != 0) a.gap(line, 3);
                if (shown >= stop) {
                    a.grow(line, new android.view.View(a));
                    continue;
                }
                String id = visible.get(shown++);
                JSONObject entry = Journal.view(day.optJSONObject(id));
                boolean done = entry != null && entry.optInt("status") == 1;
                Button tile = a.button(a.editor.name(id), done ? GREEN : entry != null ? LIGHT : PAPER,
                        done ? PAPER : INK, () -> a.editor.edit(id, date));
                tile.setTextSize(12);
                tile.setPadding(a.dp(2), a.dp(3), a.dp(2), a.dp(3));
                tile.setLines(3);
                tile.setEllipsize(TextUtils.TruncateAt.END);
                tile.setTooltipText(a.editor.name(id));
                a.grow(line, tile);
            }
            rows.addView(line);
            a.gap(rows, 4);
        }
        if (shown < visible.size()) {
            Button more = a.soft(a.getString(R.string.more), () -> {});
            more.setOnClickListener(v -> { rows.removeView(v); more(); });
            rows.addView(more);
        }
    }
}
