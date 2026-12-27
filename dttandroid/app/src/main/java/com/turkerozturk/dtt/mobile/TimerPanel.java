package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.os.SystemClock;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static com.turkerozturk.dtt.mobile.Screen.*;

/** The activity's existing one-second UI tick paints as many watches as are running. */
final class TimerPanel {
    private final MainActivity a;
    private final Journal journal;
    private final TimerBook book;
    private final Map<String, TextView> times = new LinkedHashMap<>();
    private JSONObject rows;
    private long version, next;
    private boolean busy, again, connected, automatic;
    private String failure;
    private Button bar;
    private AlertDialog dialog;
    private LinearLayout list;
    private TextView status;

    TimerPanel(MainActivity a, Journal journal) {
        this.a = a;
        this.journal = journal;
        book = new TimerBook(journal);
        reload();
    }

    void bind(boolean visible) {
        bar = null;
        if (!visible) return;
        bar = a.button("", DEEP, LIGHT, this::open);
        bar.setTextSize(16);
        bar.setSingleLine();
        bar.setEllipsize(TextUtils.TruncateAt.END);
        bar.setPadding(a.dp(10), 0, a.dp(10), 0);
        bar.setTooltipText(a.getString(R.string.watch_title));
        a.root.addView(bar, -1, a.dp(44));
        paint();
    }

    void resume() {
        next = 0;
        connected = false;
        reload();
    }

    void tick() {
        if (version != TimerBook.generation.get()) reload();
        paint();
        if (!busy && automatic && SystemClock.elapsedRealtime() >= next)
            exchange(null, false);
    }

    private void reload() {
        version = TimerBook.generation.get();
        rows = book.runs();
        automatic = book.automatic();
        if (list != null) render();
    }

    private void paint() {
        long now = System.currentTimeMillis();
        int active = 0, waiting = 0;
        JSONObject first = null;
        for (String id : Journal.keys(rows)) {
            JSONObject row = rows.optJSONObject(id);
            if (TimerBook.pending(row)) waiting++;
            if (!row.has("stoppedAt") && !row.has("rejected")) {
                active++;
                if (first == null || first.optLong("startedAt") > row.optLong("startedAt")) first = row;
            }
            TextView elapsed = times.get(id);
            if (elapsed != null) elapsed.setText(Times.hms(TimerBook.seconds(row, now)));
        }
        if (bar != null) {
            String marker = waiting > 0 ? " · ↥ " + waiting : failure != null && active > 0 ? " · !" : "";
            String text = first == null ? a.getString(R.string.watch_title) + marker + "  ＋"
                    : active + marker + "  ·  " + Times.hms(TimerBook.seconds(first, now)) + "  " + first.optString("topicName");
            if (!bar.getText().toString().equals("⏱  " + text)) bar.setText("⏱  " + text);
            bar.setTextColor(waiting > 0 || active > 0 ? AMBER : LIGHT);
        }
        if (status != null) {
            String line = failure != null ? failure : a.getString(busy ? R.string.syncing :
                    connected ? R.string.watch_connected : R.string.watch_local);
            if (waiting > 0) line += "\n" + a.getString(R.string.watch_pending, waiting);
            status.setText(line);
        }
    }

    void open() {
        if (a.journal != journal || dialog != null) return;
        LinearLayout body = a.inset(16);
        a.pair(body, a.primary(a.getString(R.string.watch_add), () -> {
            dialog.dismiss();
            a.editor.chooseMapping(this::choose);
        }), a.soft(a.getString(R.string.watch_sync), () -> exchange(null, true)));
        status = a.info(body, "");
        list = a.column();
        body.addView(list);
        CheckBox share = a.check(body, a.getString(R.string.watch_auto), book.automatic());
        share.setOnCheckedChangeListener((v, value) -> {
            book.automatic(value);
            automatic = value;
            if (value) exchange(null, true);
        });
        a.info(body, a.getString(R.string.watch_help));
        dialog = a.dialog(a.getString(R.string.watch_title), body, null, null);
        dialog.setOnDismissListener(d -> {
            if (d != dialog) return;
            times.clear();
            dialog = null;
            status = null;
            list = null;
        });
        reload();
        paint();
        if (automatic) exchange(null, false);
    }

    private void render() {
        times.clear();
        list.removeAllViews();
        List<String> ids = TimerBook.chronological(rows);
        if (ids.isEmpty()) a.info(list, a.getString(R.string.watch_empty));
        for (String id : ids) {
            JSONObject run = rows.optJSONObject(id);
            LinearLayout card = a.card(list);
            a.title(card, run.optString("topicName"));
            int mode = run.optBoolean("parallel") ? R.string.watch_parallel :
                    run.optBoolean("keepIdle") ? R.string.watch_display : R.string.watch_focus;
            a.info(card, a.getString(mode) + "\n" + a.stamp(run.optLong("startedAt"))
                    + (run.has("stoppedAt") ? " → " + a.stamp(run.optLong("stoppedAt")) : ""));
            LinearLayout line = a.row();
            TextView elapsed = a.text("", 21, GREEN, true);
            a.grow(line, elapsed);
            times.put(id, elapsed);
            if (!run.has("stoppedAt")) {
                Button stop = a.button(a.getString(R.string.watch_stop), 0xffffece9, RED, () -> stop(id));
                stop.setContentDescription(a.getString(R.string.watch_stop) + " · " + run.optString("topicName"));
                line.addView(stop);
            }
            card.addView(line);
            if (run.has("rejected")) {
                a.info(card, a.getString(R.string.watch_conflict, run.optInt("rejected"))).setTextColor(RED);
                card.addView(a.soft(a.getString(R.string.cancel_local), () ->
                        a.confirm(a.getString(R.string.watch_discard), () -> {
                            try { book.discard(run); changed(); }
                            catch (IllegalStateException stale) { a.toast(a.message(stale)); }
                        })));
            } else if (TimerBook.pending(run)) a.info(card, a.getString(R.string.waiting));
        }
    }

    void choose(String topic) {
        if (a.journal != journal) return;
        if (TimerBook.active(book.runs(), topic) != null) { open(); return; }
        String name = a.editor.name(topic);
        LinearLayout body = a.inset(16);
        Button parallel = a.primary("▶ " + a.getString(R.string.watch_parallel), () -> {});
        body.addView(parallel, -1, -2);
        a.info(body, a.getString(R.string.watch_parallel_help));
        Button display = a.soft(a.getString(R.string.watch_display), () -> {});
        body.addView(display, -1, -2);
        a.gap(body, 8);
        Button focus = a.soft(a.getString(R.string.watch_focus), () -> {});
        body.addView(focus, -1, -2);
        focus.setEnabled(a.sharedIdle());
        a.info(body, a.getString(R.string.watch_focus_help));
        AlertDialog picker = a.dialog(name, body, null, null);
        parallel.setOnClickListener(v -> start(picker, topic, name, true, true));
        display.setOnClickListener(v -> start(picker, topic, name, true, false));
        focus.setOnClickListener(v -> start(picker, topic, name, false, false));
    }

    private void start(AlertDialog picker, String topic, String name, boolean keepIdle, boolean parallel) {
        if (a.journal != journal) return;
        try {
            JSONObject row = book.start(topic, name, keepIdle, parallel, System.currentTimeMillis());
            picker.dismiss();
            if (keepIdle) changed();
            else exchange(row, true);
        } catch (IllegalArgumentException | IllegalStateException e) { a.toast(a.message(e)); }
    }

    private void stop(String id) {
        if (a.journal != journal) return;
        try {
            JSONObject row = book.stop(id, System.currentTimeMillis());
            if (row.optBoolean("keepIdle")) changed();
            else exchange(row, true);
        } catch (IllegalStateException e) { a.toast(a.message(e)); }
    }

    private void changed() {
        reload();
        paint();
        if (automatic) {
            if (busy) again = true;
            else exchange(null, false);
        }
    }

    private void exchange(JSONObject live, boolean manual) {
        if (busy) {
            if (manual) a.toast(a.getString(R.string.sync_busy));
            return;
        }
        busy = true;
        paint();
        Sync.worker.execute(() -> {
            String error = null;
            boolean already = false;
            try {
                if (journal.profile.equals(Journal.active(journal.vault)) && (manual || book.automatic()))
                    already = book.exchange(new MobileApi(journal.config()), live, manual, true);
            } catch (Exception e) {
                error = e instanceof MobileApi.Failure f && f.status == 404 ? a.getString(R.string.watch_upgrade)
                        : SyncStatus.describe(a, SyncStatus.failure(e));
            }
            String problem = error;
            boolean duplicate = already;
            a.runOnUiThread(() -> {
                busy = false;
                if (a.watches != this || a.isDestroyed() || a.isFinishing()) return;
                failure = problem;
                connected = problem == null;
                next = SystemClock.elapsedRealtime() + (connected ? 12000 : 30000);
                if (!a.foreground()) return;
                boolean updated = version != TimerBook.generation.get();
                if (live != null || updated) a.queueChanged();
                if (problem != null && manual) a.toast(problem);
                if (duplicate) a.toast(a.getString(R.string.watch_finished));
                if (updated) reload();
                paint();
                if (again && automatic) next = 0;
                again = false;
            });
        });
    }
}
