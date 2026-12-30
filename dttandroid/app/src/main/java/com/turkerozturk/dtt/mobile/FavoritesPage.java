package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static com.turkerozturk.dtt.mobile.Screen.*;

/** Quick access to today's journal entries. Only tile preferences live outside the journal. */
final class FavoritesPage {
    private static final int BATCH = 60;
    private final MainActivity a;
    final Journal journal;
    private final FavoriteGrid grid;
    private final ScrollView scroll;
    private final TextView hint;
    private final Button swap, add, settings;
    private final Button previous, routine, next;
    private Routines pages;
    private String current;
    private long nextCheck;
    private Favorites board;
    private List<Favorites.Tile> displayed;
    private String date, first;
    private boolean moving;
    private int limit = BATCH;

    FavoritesPage(MainActivity a, Button counter) {
        this.a = a;
        journal = a.journal;
        LinearLayout tools = a.row();
        int gap = a.dp(6);
        tools.setPadding(gap, gap, gap, 0);
        a.grow(tools, counter);
        add = tool(tools, "＋", R.string.fav_choose, this::choose);
        swap = tool(tools, "⇅", R.string.fav_swap, () -> {
            if (!cancelSwap()) { moving = true; render(); }
        });
        settings = tool(tools, "⚙", R.string.fav_settings, () -> controls().settings());
        a.content.addView(tools);
        var nav = a.row();
        nav.setPadding(gap,gap,gap,0);
        previous = a.soft("‹", () -> menu().step(-1));
        previous.setContentDescription(a.getString(R.string.r_prev));
        next = a.soft("›", () -> menu().step(1));
        next.setContentDescription(a.getString(R.string.r_next));
        previous.setTextSize(24);
        next.setTextSize(24);
        routine = a.soft("", () -> menu().open(pages));
        routine.setMaxLines(2);
        routine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        nav.addView(previous,a.dp(48),a.dp(48));
        a.grow(nav, routine);
        nav.addView(next,a.dp(48),a.dp(48));
        a.content.addView(nav);
        hint = a.info(a.content, "");
        hint.setGravity(Gravity.CENTER);
        grid = new FavoriteGrid(a);
        scroll = grid.scrolling();
        a.grow(a.content, scroll);
    }

    private Button tool(LinearLayout row, String symbol, int label, Runnable click) {
        Button button = a.soft(symbol, click);
        button.setTextSize(22);
        button.setContentDescription(a.getString(label));
        button.setTooltipText(a.getString(label));
        a.gap(row, 5);
        row.addView(button, a.dp(48), a.dp(48));
        return button;
    }

    private RoutineMenu menu() {
        return new RoutineMenu(a,current,() -> refresh(journal.today()));
    }

    private Routines.Page active(java.time.ZoneId zone) {
        if (moving && pages.find(current) != null) return pages.find(current);
        return pages.active(java.time.LocalDateTime.now(zone), pages.following() ? VisitService.places(a) : null);
    }

    // Consult the clock and live geofence state only. No storage reads or grid rebuild on an unchanged tick.
    void tick(java.time.ZoneId zone) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (moving || pages == null || !pages.following() || now < nextCheck) return;
        nextCheck = now + 5000;
        if (!active(zone).id.equals(current)) refresh(date);
    }

    void refresh(String day) {
        date = day;
        try {
            pages = new Routines(journal);
            var page = active(journal.zone());
            if (!page.id.equals(current)) {
                current = page.id;
                limit = BATCH;
                first = null;
                scroll.scrollTo(0,0);
            }
            String title = current.isEmpty() ? a.getString(R.string.r_default) : page.name;
            String mode = !pages.enabled() ? "" : " · " + a.getString(pages.following() ? R.string.r_auto_short : R.string.r_pin);
            routine.setText("☰  " + title + mode);
            routine.setContentDescription(a.getString(R.string.r_title) + " · " + title + mode);
            board = pages.load(current);
        } catch (RuntimeException failure) {
            // Keep the journal usable and never overwrite a layout we could not read.
            moving = false;
            first = null;
            pages = null;
            routine.setText(R.string.r_title);
            routine.setEnabled(false);
            previous.setEnabled(false);
            next.setEnabled(false);
            grid.removeAllViews();
            hint.setText(R.string.fav_unavailable);
            add.setEnabled(false);
            settings.setEnabled(false);
            swap.setEnabled(false);
            return;
        }
        if (first != null && !board.contains(first)) first = null;
        render();
    }

    private void save(String target, Favorites edited) {
        if (journal != a.journal || !journal.profile.equals(Journal.active(a.vault))) throw Issue.EDIT_CHANGED.state();
        try {
            new Routines(journal).save(target,edited);
        } catch (RuntimeException failure) {
            refresh(date);
            throw Issue.STORAGE_ACCESS.state(failure);
        }
        refresh(journal.today());
    }

    private FavoriteSettings controls() {
        String target = current;
        return new FavoriteSettings(a, board, target, edited -> save(target,edited));
    }

    private void choose() {
        if (a.catalog.topics.isEmpty()) {
            a.sync(true, true);
            return;
        }
        String target = current;
        Favorites editing = board;
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        for (var tile : displayed) selected.add(tile.id);
        var before = new LinkedHashSet<>(selected);
        a.editor.chooseFavorites(selected, () -> {
            for (String id : before) if (!selected.contains(id)) editing.remove(id);
            for (String id : selected) editing.add(id);
            save(target,editing);
        });
    }

    boolean cancelSwap() {
        if (!moving) return false;
        moving = false;
        first = null;
        render();
        return true;
    }

    private void move(Favorites.Tile tile) {
        if (first == null || first.equals(tile.id)) {
            first = first == null ? tile.id : null;
            render();
            return;
        }
        for (var other : displayed) if (other.id.equals(first)) {
            board.swap(displayed, other, tile);
            first = null;
            try { save(current,board); }
            catch (IllegalStateException failure) { a.toast(a.message(failure)); }
            return;
        }
    }

    private void render() {
        Locale locale = a.getResources().getConfiguration().getLocales().get(0);
        displayed = board.sorted(a.catalog, locale);
        if (displayed.size() < 2) { moving = false; first = null; }
        swap.setEnabled(displayed.size() > 1);
        swap.setAlpha(swap.isEnabled() ? 1 : .45f);
        swap.setText(moving ? "✓" : "⇅");
        swap.setContentDescription(a.getString(moving ? R.string.fav_end_swap : R.string.fav_swap));
        swap.setTooltipText(swap.getContentDescription());
        routine.setEnabled(!moving);
        previous.setEnabled(!moving && pages.pages().size()>1);
        next.setEnabled(previous.isEnabled());
        settings.setEnabled(!moving);
        add.setEnabled(!moving);
        hint.setText(moving ? (first == null ? R.string.fav_pair : R.string.fav_second)
                : displayed.isEmpty() ? R.string.fav_empty : R.string.fav_hint);
        hint.setTextColor(moving ? GREEN : SUB);
        grid.reset(board);
        scroll.setBackgroundColor(board.background);
        JSONObject day = journal.day(date);
        // As on Today, avoid creating thousands of views on an older phone.
        for (int i = 0; i < Math.min(limit, displayed.size()); i++) {
            var tile = displayed.get(i);
            String name = a.editor.name(tile.id);
            String label = tile.label.isEmpty() ? name : tile.label;
            boolean missing = !a.catalog.topics.containsKey(tile.id);
            JSONObject slot = day.optJSONObject(tile.id);
            JSONObject value = Journal.view(slot);
            int status = value == null ? -1 : value.optInt("status");
            String badge = missing ? "?" : slot != null && slot.has("conflict") ? "!"
                    : status == 1 ? "✓" : status == 2 ? "!" : value == null ? "" : "•";
            String symbol = "";
            if (board.icons && tile.icon) {
                symbol = tile.symbol;
                if (symbol.isEmpty() && a.catalog.emoji != null) symbol = a.catalog.emoji.optString(tile.id);
                if (!symbol.isEmpty() && !hint.getPaint().hasGlyph(symbol)) symbol = "";
                if (symbol.isEmpty() && label.length() > 1)
                    symbol = label.substring(0, label.offsetByCodePoints(0, 1)).toUpperCase(locale);
            }
            var v = new FavoriteGrid.Tile(a, tile.width, tile.height, board.font, tile.color,
                    label, symbol, badge, tile.id.equals(first));
            v.setContentDescription(name + " · " + (missing ? a.getString(R.string.fav_missing)
                    : value == null ? a.getString(R.string.missing_entry) : a.editor.state(status)));
            v.setOnClickListener(view -> {
                if (moving) move(tile);
                else if (missing) controls().edit(tile);
                else quick(tile);
            });
            if (!moving) v.setOnLongClickListener(view -> { controls().edit(tile); return true; });
            grid.addView(v);
        }
        if (displayed.size() > limit) {
            String label = a.getString(R.string.more);
            var more = new FavoriteGrid.Tile(a, 0, 1, board.font, LIGHT, label, "↓", "", false);
            more.setContentDescription(label);
            more.setOnClickListener(v -> { limit += BATCH; render(); });
            grid.addView(more);
        } else if (!moving) {
            int action = a.catalog.topics.isEmpty() ? R.string.get_topics : R.string.fav_add;
            var plus = new FavoriteGrid.Tile(a, 1, 1, board.font, 0xffe0ebe9, a.getString(action), "⊕", "", false);
            plus.setOnClickListener(v -> choose());
            plus.setContentDescription(a.getString(action));
            grid.addView(plus);
        }
    }

    private void quick(Favorites.Tile tile) {
        quick(tile, tile.id);
    }

    private void quick(Favorites.Tile tile, String id) {
        if (journal != a.journal || !a.catalog.topics.containsKey(id)) {
            a.toast(a.getString(R.string.edit_changed));
            return;
        }
        String target = current;
        String name = a.editor.name(id), today = journal.today();
        JSONObject slot = journal.day(today).optJSONObject(id);
        JSONObject value = Journal.view(slot);
        boolean done = value != null && value.optInt("status") == 1;
        LinearLayout body = a.inset(16);
        a.title(body, name);
        Button related = a.soft(a.getString(R.string.qf_related), () -> {});
        a.info(body, a.catalog.topics.get(id).path + "  ·  #" + id);
        String state = value == null ? a.getString(R.string.missing_entry)
                : a.editor.state(value.optInt("status")) + "  ·  " + Times.hms(value.optLong("seconds"));
        a.info(body, today + "  ·  " + state);
        if (value != null && !value.optString("note").isEmpty()) {
            TextView note = a.info(body, value.optString("note"));
            note.setMaxLines(4);
            note.setTextSize(16);
        }
        long now = System.currentTimeMillis();
        long start = Journal.idleStart(journal.clock(), now, journal.zone());
        Button time = a.button(a.getString(R.string.add_time) + "  " + Times.hms((now - start) / 1000), AMBER, INK, () -> {});
        time.setTextSize(18);
        body.addView(time, -1, -2);
        a.gap(body, 6);
        body.addView(related, -1, -2);
        a.gap(body, 8);
        Button status = a.primary(a.getString(done ? R.string.fav_reopen : R.string.finish), () -> {});
        Button edit = a.soft(a.getString(R.string.fav_entry), () -> {});
        a.pair(body, status, edit);
        a.gap(body, 8);
        Button tileSettings = a.soft(a.getString(R.string.fav_edit), () -> {});
        Button watch = a.soft("⏱ " + a.getString(R.string.watch_title), () -> {});
        if (!id.startsWith("-")) a.pair(body, watch, tileSettings);
        else body.addView(tileSettings, -1, -2);
        AlertDialog dialog = a.dialog(a.getString(R.string.tab_today), body, null, null);
        if (!id.equals(tile.id)) tileSettings.setVisibility(android.view.View.GONE);
        related.setOnClickListener(v -> TopicChoices.byTag(a, id, false, choice -> {
            dialog.dismiss();
            quick(tile, choice);
        }));
        watch.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal) a.watches.choose(id);
        });
        time.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal) a.editor.oneTopic(id, name);
            else a.toast(a.getString(R.string.edit_changed));
        });
        edit.setOnClickListener(v -> {
            dialog.dismiss();
            if (journal == a.journal && today.equals(journal.today())) a.editor.edit(id, today);
            else a.toast(a.getString(R.string.edit_changed));
        });
        tileSettings.setOnClickListener(v -> {
            dialog.dismiss();
            if (target.equals(current)) for (var t : displayed) if (t.id.equals(id)) { controls().edit(t); return; }
            a.toast(a.getString(R.string.edit_changed));
        });
        status.setOnClickListener(v -> {
            dialog.dismiss();
            try {
                if (!journal.today().equals(today) || journal != a.journal) throw Issue.EDIT_CHANGED.state();
                journal.edit(today, id, Journal.version(slot), obj("kind", "SET", "status", done ? 0 : 1));
                a.changed();
            } catch (IllegalStateException e) { a.toast(a.message(e)); }
        });
    }
}
