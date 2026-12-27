package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import static com.turkerozturk.dtt.mobile.Json.*;

/** Foreground clock checks. With explicit opt-in, only queued time deltas are sent automatically. */
final class ClockPanel {
    private static final ExecutorService network = Executors.newSingleThreadExecutor();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss", Locale.ROOT);
    private final MainActivity a;
    private final PhoneClock clock;
    private final ZoneId zone;
    private AlertDialog dialog;
    private TextView phone, web, status, notice;
    private Button send, take, resume;
    private TextView ends;
    private long localEnd;
    private JSONObject snapshot;
    private boolean online, busy, confirming, saved, editing;
    private long next, readAt;
    private String receipt;
    private int failure, badgeLabel;
    private Button badge;
    private TextView sharedState;
    private CheckBox sharing, receive;
    private PhoneClock.Follow result = PhoneClock.Follow.STALE;
    private boolean pending, uploading;
    private long retryUpload, generation = -1;
    private Runnable beforeAdd;

    ClockPanel(MainActivity a, PhoneClock clock) {
        this.a = a;
        this.clock = clock;
        zone = ZoneId.of(clock.zone);
    }

    boolean shared() { return clock.shared; }

    void bind(Button button) {
        badge = button;
        badgeLabel = 0;
        showBadge();
    }

    void refresh() {
        next = 0;
        generation = -1;
        online = false;
        failure = 0;
        result = PhoneClock.Follow.STALE;
    }

    void pause() {
        beforeAdd = null;
        refresh();
    }

    private int statusLabel() {
        if (!clock.shared) return R.string.idle_transfer;
        if (!live()) return failure == 0 ? R.string.idle_connecting : failure;
        if (result == PhoneClock.Follow.PAUSED) return R.string.idle_unavailable;
        if (result == PhoneClock.Follow.SKEW) return R.string.idle_skew;
        if (result == PhoneClock.Follow.OVERLAP) return R.string.idle_overlap;
        if (uploading) return R.string.idle_sending;
        if (pending || result == PhoneClock.Follow.LOCAL) return R.string.idle_waiting;
        if (result == PhoneClock.Follow.STALE) return R.string.idle_connecting;
        return R.string.idle_aligned;
    }

    private void showBadge() {
        int label = statusLabel();
        String description = a.getString(label);
        if (badge != null && badgeLabel != label) {
            badgeLabel = label;
            boolean checking = label == R.string.idle_connecting || label == R.string.idle_sending;
            boolean warning = clock.shared && !checking && label != R.string.idle_aligned;
            String symbol = !clock.shared ? "⇄" : checking ? "⇄…" : warning ? "⇄!" : "⇄✓";
            if (!symbol.contentEquals(badge.getText())) badge.setText(symbol);
            badge.setTextSize(clock.shared ? 16 : 21);
            badge.setTextColor(warning ? Screen.AMBER : Screen.PAPER);
            badge.setTooltipText(description);
            badge.setContentDescription(description);
        }
        if (sharedState != null) {
            sharedState.setVisibility(clock.shared ? android.view.View.VISIBLE : android.view.View.GONE);
            sharedState.setText(description + (live() ? " · " + time(snapshot.optLong("now")) : ""));
        }
    }

    // Obtain the start before the picker captures it. Journal.credit checks it again on save.
    void beforeAdd(Runnable action) {
        if (!clock.shared) { action.run(); return; }
        if (beforeAdd != null) return;
        beforeAdd = action;
        long now = SystemClock.elapsedRealtime();
        if ((live() && now - readAt < 1500) || (failure == R.string.idle_offline && now < next)) {
            continueAdd();
        } else {
            next = 0;
            if (listening() && !busy) checkIn();
        }
    }

    private void continueAdd() {
        Runnable action = beforeAdd;
        beforeAdd = null;
        if (action == null || !a.receiving(this) || !a.onClockPage()) return;
        if (live() && (result == PhoneClock.Follow.PAUSED || result == PhoneClock.Follow.OVERLAP
                || webStart() > clock.start(System.currentTimeMillis()))) {
            a.toast(a.getString(statusLabel()));
            return;
        }
        if (!live() || result == PhoneClock.Follow.SKEW || result == PhoneClock.Follow.STALE)
            a.toast(a.getString(R.string.idle_local));
        action.run();
    }

    void credited() {
        if (!clock.shared) return;
        pending = true;
        retryUpload = next = 0;
        flush();
    }

    private void flush() {
        if (uploading || !clock.shared || !pending || SystemClock.elapsedRealtime() < retryUpload) return;
        uploading = true;
        retryUpload = SystemClock.elapsedRealtime() + 60_000;
        showBadge();
        Sync.worker.execute(() -> {
            try { Sync.flushIdle(clock.journal); }
            catch (Exception ignored) { /* Retain pending changes for retry or explicit sync. */ }
            a.runOnUiThread(() -> {
                uploading = false;
                if (!a.receiving(this)) return;
                pending = clock.journal.pendingTime();
                generation = Sync.generation;
                next = 0;
                if (!pending) result = PhoneClock.Follow.STALE;
                showBadge();
            });
        });
    }

    void independent() {
        if (!clock.shared) return;
        clock.share(false);
        if (a.watches != null) a.watches.resume();
        if (sharing != null) sharing.setChecked(false);
        showBadge();
    }

    private boolean visible() { return dialog != null && dialog.isShowing(); }
    private boolean listening() { return a.receiving(this) && (clock.shared || clock.enabled || visible()); }
    private boolean live() { return online && SystemClock.elapsedRealtime() - readAt < 15_000; }
    private long webStart() { return snapshot == null ? 0 : snapshot.optLong("since"); }

    private String time(long ms) {
        return STAMP.format(Instant.ofEpochMilli(ms).atZone(zone));
    }

    private String duration(long start) {
        return Times.hms(Math.max(0, System.currentTimeMillis() - start) / 1000);
    }

    void open() {
        LinearLayout body = a.inset(16);
        a.info(body, a.getString(R.string.idle_device, clock.code(), clock.zone));
        phone = a.title(body, "");
        web = a.title(body, "");
        status = a.info(body, "");
        send = a.primary(a.getString(R.string.idle_to_web), () -> confirm(true));
        take = a.soft(a.getString(R.string.idle_to_phone), () -> confirm(false));
        a.pair(body, send, take);
        ends = a.info(body, "");
        resume = a.soft(a.getString(R.string.idle_continue), this::resume);
        body.addView(resume, -1, -2);
        localEnd = clock.journal.clock().optLong("recordedUntil");
        notice = a.info(body, "");
        sharing = a.check(body, a.getString(R.string.idle_shared), clock.shared);
        sharedState = a.info(body, "");
        a.info(body, a.getString(R.string.idle_shared_help));
        receive = a.check(body, a.getString(R.string.idle_receive), clock.enabled);
        receive.setEnabled(!clock.shared);
        receive.setOnCheckedChangeListener((v, checked) -> clock.enable(checked));
        sharing.setOnCheckedChangeListener((v, checked) -> {
            receive.setEnabled(!checked);
            if (checked == clock.shared) return;
            clock.share(checked);
            if (a.watches != null) a.watches.resume();
            retryUpload = 0;
            refresh();
            tick(clock.start(System.currentTimeMillis()));
        });
        a.info(body, a.getString(R.string.idle_help));
        a.pair(body, a.soft(a.getString(R.string.refresh), () -> {
            notice.setText("");
            next = 0;
            tick(clock.start(System.currentTimeMillis()));
        }), a.soft(a.getString(R.string.idle_manual), this::manual));
        dialog = a.dialog(a.getString(R.string.idle_transfer), body, null, null);
        dialog.setOnDismissListener(d -> {
            if (dialog == d) {
                dialog = null;
                phone = web = status = notice = null;
                send = take = resume = null;
                ends = sharedState = null;
                sharing = receive = null;
            }
        });
        if (!live()) {
            snapshot = clock.cached();
            online = false;
            failure = 0;
        }
        next = 0;
        tick(clock.start(System.currentTimeMillis()));
    }

    private void draw(long local) {
        showBadge();
        if (!visible()) return;
        localEnd = clock.journal.clock().optLong("recordedUntil");
        long remote = webStart();
        boolean current = live();
        phone.setText(a.getString(R.string.idle_phone, duration(local)));
        web.setText(a.getString(current ? R.string.idle_web : R.string.idle_last_web,
                remote > 0 ? duration(remote) : "—"));
        boolean covered = remote > 0 && remote < snapshot.optLong("recordedUntil");
        if (current) {
            String message = remote == 0 ? a.getString(R.string.idle_unavailable)
                    : a.getString(R.string.idle_started, time(remote));
            if (remote > 0) {
                boolean phoneCovered = local < snapshot.optLong("recordedUntil");
                if (covered && phoneCovered) message += "\n" + a.getString(R.string.idle_overlap);
                else if (covered) message += "\n" + a.getString(R.string.idle_web_overlap);
                else if (phoneCovered) message += "\n" + a.getString(R.string.idle_phone_overlap);
            }
            status.setText(message);
        } else {
            String hint = a.getString(failure == 0 ? R.string.idle_connecting : failure);
            if (snapshot != null && snapshot.has("now")) hint += "\n" + a.getString(R.string.idle_seen, time(snapshot.optLong("now")));
            if (remote > 0) hint += "\n" + a.getString(R.string.idle_started, time(remote));
            if (covered) hint += "\n" + a.getString(R.string.idle_overlap);
            status.setText(hint);
        }
        long serverEnd = snapshot == null ? 0 : snapshot.optLong("recordedUntil");
        long latest = Math.max(serverEnd, localEnd);
        ends.setVisibility(latest > 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        ends.setText(a.getString(R.string.idle_ends, localEnd == 0 ? "—" : time(localEnd),
                serverEnd == 0 ? "—" : time(serverEnd)));
        resume.setVisibility(latest > local && latest <= System.currentTimeMillis() &&
                ((current && remote > 0) || failure == R.string.idle_offline) ? android.view.View.VISIBLE : android.view.View.GONE);
        resume.setEnabled(!busy && !confirming);
        send.setEnabled(current && remote > 0 && local >= snapshot.optLong("recordedUntil") && !confirming && !busy);
        take.setText(current ? R.string.idle_to_phone : R.string.idle_cached);
        take.setEnabled(remote > 0 && !covered && !confirming && !busy && (current || failure == R.string.idle_offline));
    }

    void tick(long local) {
        if (!listening()) return;
        if (clock.shared && generation != Sync.generation) {
            generation = Sync.generation;
            pending = clock.journal.pendingTime();
            next = 0;
        }
        draw(local);
        if (!busy && !confirming && !editing && SystemClock.elapsedRealtime() >= next) checkIn();
    }

    private interface Operation { JSONObject call(MobileApi api) throws Exception; }

    private void run(Operation operation, Consumer<JSONObject> done) {
        busy = true;
        if (visible()) { send.setEnabled(false); take.setEnabled(false); }
        JSONObject config = clock.journal.config();
        network.execute(() -> {
            try {
                JSONObject reply = operation.call(new MobileApi(config));
                a.runOnUiThread(() -> {
                    busy = false;
                    if (a.receiving(this)) {
                        done.accept(reply);
                        if (visible() || clock.shared) draw(clock.start(System.currentTimeMillis()));
                    }
                });
            } catch (Exception problem) {
                a.runOnUiThread(() -> {
                    busy = false;
                    if (!a.receiving(this)) return;
                    online = false;
                    failure = R.string.idle_offline;
                    if (problem instanceof MobileApi.Failure error) {
                        failure = switch (error.status) {
                            case 400 -> R.string.idle_skew;
                            case 404 -> R.string.idle_upgrade;
                            case 409 -> R.string.clock_changed;
                            case 422 -> R.string.idle_overlap;
                            default -> error.issue.label;
                        };
                    } else if (problem instanceof IllegalArgumentException) failure = R.string.idle_upgrade;
                    next = SystemClock.elapsedRealtime() + (visible() ? 6000 : 30000);
                    draw(clock.start(System.currentTimeMillis()));
                    continueAdd();
                });
            }
        });
    }

    private void remember(JSONObject webClock) {
        snapshot = webClock;
        PhoneClock.cache(clock.journal, webClock);
        online = true;
        readAt = SystemClock.elapsedRealtime();
        failure = 0;
        next = readAt + (visible() ? 3500 : 9000);
    }

    private void checkIn() {
        JSONObject request = clock.contact(System.currentTimeMillis(), receipt, saved);
        run(api -> api.contact(request), response -> {
            if (!listening()) return;
            receipt = null;
            JSONObject webClock = response.optJSONObject("clock");
            if (webClock == null || (clock.shared && !response.optBoolean("sharedIdle"))) {
                online = false;
                failure = R.string.idle_upgrade;
                next = SystemClock.elapsedRealtime() + 30000;
                continueAdd();
                return;
            }
            remember(webClock);
            JSONObject offer = response.optJSONObject("offer");
            if (offer != null && !confirming && !editing) {
                receipt = offer.optString("ticket");
                saved = false;
                if (offer.optLong("until") > System.currentTimeMillis()) {
                    saved = adopt(webClock, offer.optLong("expected"));
                }
                // The server only shows success after this second contact.
                checkIn();
                return;
            }
            if (clock.shared && request.optBoolean("shared") && !confirming && !editing) {
                result = clock.follow(webClock, request.optLong("since"), System.currentTimeMillis());
                if (result == PhoneClock.Follow.UPDATED) {
                    a.clockChanged(webStart());
                    if (a.onClockPage()) a.toast(a.getString(R.string.idle_followed, duration(webStart())));
                    next = 0; // Report the adopted start to the browser.
                } else if (result == PhoneClock.Follow.STALE) next = 0;
                if (pending && !uploading) flush();
            } else if (clock.shared && !request.optBoolean("shared")) next = 0;
            continueAdd();
        });
    }

    private void showResult(String text) {
        if (visible()) notice.setText(text);
        a.toast(text);
    }

    private boolean adopt(JSONObject source, long expected) {
        try {
            clock.adopt(source, expected, System.currentTimeMillis());
            a.clockChanged(source.optLong("since"));
            showResult(a.getString(R.string.idle_received));
            return true;
        } catch (IllegalStateException | IllegalArgumentException stale) {
            showResult(a.message(stale));
            return false;
        }
    }

    private void confirm(boolean publish) {
        if (busy || confirming || webStart() <= 0) return;
        long local = clock.start(System.currentTimeMillis()), remote = webStart();
        boolean cached = !live();
        if (publish && cached) return;
        String question = a.getString(publish ? R.string.idle_confirm_web : R.string.idle_confirm_phone,
                duration(publish ? remote : local), duration(publish ? local : remote));
        if (cached) question += "\n" + a.getString(R.string.idle_cache_warning, time(snapshot.optLong("now")));
        JSONObject selected = snapshot;
        ask(question, () -> {
            long now = System.currentTimeMillis();
            if (local != clock.start(now)) { showResult(a.getString(R.string.clock_changed)); return; }
            if (cached) {
                adopt(selected, local);
            } else if (publish) {
                run(api -> api.publish(local, now, clock.zone, remote), result -> {
                    remember(result);
                    showResult(a.getString(R.string.idle_sent));
                });
            } else {
                // Re-read after confirmation. A new web entry invalidates the preview.
                run(MobileApi::test, info -> {
                    JSONObject actual = info.optJSONObject("idle");
                    if (actual == null || remote != actual.optLong("since")) {
                        showResult(a.getString(R.string.clock_changed));
                        next = 0;
                    } else {
                        remember(actual);
                        adopt(actual, local);
                    }
                });
            }
        });
    }

    private void ask(String message, Runnable yes) {
        confirming = true;
        a.showDialog(new AlertDialog.Builder(a).setMessage(message)
                .setNegativeButton(a.getString(R.string.cancel), null)
                .setPositiveButton(a.getString(R.string.confirm), (d, w) -> {
                    if (visible() && a.receiving(this)) {
                        notice.setText("");
                        yes.run();
                    }
                }).setOnDismissListener(d -> confirming = false).create());
    }

    private void resume() {
        if (busy || confirming) return;
        long now = System.currentTimeMillis(), local = clock.start(now);
        long end = Math.max(localEnd, snapshot == null ? 0 : snapshot.optLong("recordedUntil"));
        if (end <= local || end > now) return;
        String question = a.getString(R.string.idle_resume_confirm, time(end), duration(end));
        boolean cached = !live();
        if (cached) question += "\n" + a.getString(R.string.idle_offline);
        JSONObject recovered = obj("since", end, "now", now, "zone", clock.zone, "recordedUntil", end);
        ask(question, () -> {
            if (cached) { adopt(recovered, local); return; }
            run(MobileApi::test, info -> {
                JSONObject fresh = info.optJSONObject("idle");
                if (fresh == null || fresh.optLong("since") == 0 || fresh.optLong("recordedUntil") != end) {
                    showResult(a.getString(R.string.clock_changed));
                    next = 0;
                } else {
                    remember(fresh);
                    adopt(recovered, local);
                }
            });
        });
    }

    private void manual() {
        LinearLayout body = a.inset(16);
        long start = clock.start(System.currentTimeMillis());
        EditText input = a.input(body, a.getString(R.string.idle_time_field, clock.zone), "", false);
        input.setHint("14:05:30");
        CheckBox yesterday = a.check(body, a.getString(R.string.idle_yesterday), false);
        a.info(body, a.getString(R.string.idle_manual_tip));
        editing = true;
        a.dialog(a.getString(R.string.idle_manual), body, a.getString(R.string.confirm), d -> {
            long now = System.currentTimeMillis();
            long since = clock.manualStart(input.getText().toString(), yesterday.isChecked(), now);
            d.dismiss();
            String question = a.getString(R.string.idle_confirm_phone, duration(start), duration(since));
            if (clock.shared) question += "\n" + a.getString(R.string.idle_local_reset);
            ask(question, () -> {
                if (adopt(obj("since", since, "now", now, "zone", clock.zone, "recordedUntil", 0), start))
                    independent();
            });
        }).setOnDismissListener(d -> editing = false);
    }
}
