package com.turkerozturk.dtt.mobile;

import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.widget.*;

import org.json.JSONObject;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import static com.turkerozturk.dtt.mobile.Json.*;

public final class MainActivity extends Screen {
    static final int TODAY = 0, TOPICS = 1, NOTE = 2, WEB = 3, SETTINGS = 4, QUEUE = 5, FOOD = 6, FAVORITES = 7, STATS = 8, CAPTURE = 9;
    final ShareSheet shares = new ShareSheet(this);
    final ChatFiles chatFiles = new ChatFiles(this);
    final CommunicationImport communications = new CommunicationImport(this);
    final CapturePage captures = new CapturePage(this);
    private ReportsPage reports;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final int[] TABS = {R.string.tab_today, R.string.tab_topics, R.string.tab_note,
            R.string.tab_web, R.string.tab_settings};
    private static final int[] NAV = {TODAY, FOOD, TOPICS, NOTE, WEB, SETTINGS};
    private FoodPage food;
    private FavoritesPage favorites;
    private int tab;
    private boolean resumed, syncing;
    EditText scratch;
    private Transfers transfers;
    FavoriteFiles layouts;
    private Button counter;
    private ClockPanel clockPanel;
    TimerPanel watches;
    private TextView summary;
    private long since, generation;
    private String shownDay;
    private boolean compact, grid;
    private float downX, downY;
    private boolean swiping;
    private EditText todayFilter;
    private String todayQuery = "";
    Journal journal;
    Catalog catalog;
    final GpsNote gps = new GpsNote(this);
    final TopicFiles topicFiles = new TopicFiles(this);
    Entries editor;
    private PreferencesPage settings;
    private final SamsungSteps steps = new SamsungSteps();
    LinearLayout content;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        IdleAlarm.channel(this);
        editor = new Entries(this);
        topicFiles.restore(state);
        transfers = new Transfers(this, state);
        layouts = new FavoriteFiles(this, state);
        settings = new PreferencesPage(this);
        try {
            bind();
            captures.restore(state);
            tab = state == null ? (paired() ? homePage() : SETTINGS) : state.getInt("tab");
            show(tab);
            if (!shares.restore(state)) handle(getIntent());
        } catch (RuntimeException problem) {
            startupFailed(problem);
        }
    }

    // Do not retry vault reads in onResume after a failed launch or reset the user's profile.
    private void startupFailed(RuntimeException problem) {
        journal = null;
        resumed = false;
        handler.removeCallbacks(tick);
        steps.detach();
        root.removeAllViews();
        String code = problem.getClass().getSimpleName();
        for (StackTraceElement frame : problem.getStackTrace()) {
            if (frame.getClassName().startsWith("com.turkerozturk.dtt.mobile.")) {
                code += " " + frame.getFileName() + " " + frame.getLineNumber();
                break;
            }
        }
        android.util.Log.e("DTT", "Startup failed: " + code);
        LinearLayout help = inset(20);
        int message = Issue.find(problem.getMessage()) == Issue.STORAGE_ACCESS ? R.string.locked : R.string.startup_failure;
        help.addView(text(getString(message), 18, PAPER, true));
        gap(help, 12);
        help.addView(text(getString(R.string.startup_code, code), 14, LIGHT, false));
        gap(help, 12);
        help.addView(soft(getString(R.string.retry), this::recreate));
        root.addView(scroll(help));
    }

    void bind() {
        Journal next = new Journal(vault, Journal.active(vault));
        Catalog nextCatalog = new Catalog(next.catalog());
        IdleAlarm.reschedule(this);
        // onResume must never see a profile without its matching catalog.
        catalog = nextCatalog;
        journal = next;
        clockPanel = paired() ? new ClockPanel(this, new PhoneClock(journal)) : null;
        watches = paired() ? new TimerPanel(this, journal) : null;
        if (resumed) VisitService.resume(this, false);
    }

    boolean sharedIdle() { return clockPanel != null && clockPanel.shared(); }

    int homePage() {
        return getSharedPreferences("display",0).getBoolean("startFavorites", false) ? FAVORITES : TODAY;
    }

    boolean onClockPage() { return tab == TODAY || tab == FAVORITES; }

    boolean receiving(ClockPanel panel) {
        return resumed && clockPanel == panel && (onClockPage() || panel.shared())
                && paired() && !isFinishing() && !isDestroyed();
    }

    void beforeIdle(Runnable action) {
        if (clockPanel != null) clockPanel.beforeAdd(action);
    }

    void credited() {
        IdleAlarm.reschedule(this);
        changed();
        if (clockPanel != null) clockPanel.credited();
    }

    void clockChanged(long start) {
        since = start;
        if (counter != null) updateCounter(System.currentTimeMillis());
        IdleAlarm.reschedule(this);
    }

    boolean foreground() { return resumed; }

    boolean paired() { return journal != null && !journal.profile.isEmpty(); }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    private void handle(Intent intent) {
        if (shares.receive(intent)) return;
        if (IdleAlarm.OPEN.equals(intent.getAction()) && paired()) {
            intent.setAction(null);
            show(TODAY);
            editor.split();
        }
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        if (food != null) food.flush();
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        captures.save(out);
        topicFiles.save(out);
        transfers.saveState(out);
        shares.saveState(out);
        layouts.saveState(out);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        shares.result(code, result, data);
        chatFiles.result(code, result, data);
        topicFiles.result(code, result, data);
        transfers.fileResult(code, result, data);
        layouts.result(code, result, data);
    }

    @Override protected void onResume() {
        super.onResume();
        if (journal == null || catalog == null) return;
        try {
            resumed = true;
            if (!journal.profile.equals(Journal.active(vault))) bind();
            else VisitService.resume(this, false);
            if (paired()) IdleAlarm.reschedule(this);
            if (watches != null) watches.resume();
            if (tab == TODAY || tab == SETTINGS || tab == QUEUE) show(tab);
            else if (tab == FOOD && paired()) refreshFood();
            else if (tab == FAVORITES) refreshFavorites();
            else if (tab == STATS && paired()) refreshReports();
            handler.post(tick);
            if (paired() && journal.config().optBoolean("auto")) sync(false, false);
        } catch (RuntimeException problem) {
            startupFailed(problem);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        gps.permission(code);
        captures.permission(code);
        communications.permission(code);
        if (code == SamsungSteps.REQUEST || code == VisitSettings.REQUEST) {
            if (tab == SETTINGS) show(SETTINGS);
        } else if (code == 77) {
            IdleAlarm.reschedule(this);
            if (results.length == 0 || results[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                toast(getString(R.string.notice_needed));
            }
        }
    }

    @Override protected void onStop() {
        gps.stop(false);
        VisitService.hidden();
        super.onStop();
    }

    @Override protected void onPause() {
        resumed = false;
        if (clockPanel != null) clockPanel.pause();
        if (food != null) food.flush();
        steps.detach();
        handler.removeCallbacks(tick);
        saveScratch();
        captures.pause();
        super.onPause();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (paired() && (tab == TODAY || tab == FAVORITES)) {
                if (!shownDay.equals(LocalDate.now(activeZone).toString()) || generation != Sync.generation) {
                    if (tab == FAVORITES) refreshFavorites();
                    else {
                        if (generation != Sync.generation) catalog = new Catalog(journal.catalog());
                        show(TODAY);
                    }
                }
                if (favorites != null && hasWindowFocus()) favorites.tick(activeZone);
                if (counter != null) updateCounter(System.currentTimeMillis());
            }
            if (clockPanel != null) clockPanel.tick(since);
            if (watches != null) watches.tick();
            if (tab == FOOD && paired() && (generation != Sync.generation || !shownDay.equals(LocalDate.now(activeZone).toString())))
                refreshFood();
            if (reports != null && (generation != Sync.generation || !shownDay.equals(LocalDate.now(activeZone).toString())))
                refreshReports();
            handler.postDelayed(this, 1000);
        }
    };
    private java.time.ZoneId activeZone;

    private void resetClock() {
        long displayedStart = since;
        String question = getString(R.string.reset_question);
        if (clockPanel != null && clockPanel.shared()) question += "\n" + getString(R.string.idle_local_reset);
        confirm(question, () -> {
            synchronized (vault) {
                long resetAt = System.currentTimeMillis();
                JSONObject previous = journal.clock();
                if (Journal.idleStart(previous, resetAt, activeZone) != displayedStart) {
                    toast(getString(R.string.clock_changed));
                    return;
                }
                if (clockPanel != null) clockPanel.independent();
                vault.put("clock/" + journal.profile, obj("since", resetAt, "recordedUntil", previous.optLong("recordedUntil")));
            }
            IdleAlarm.reschedule(this);
            show(TODAY);
        });
    }

    private void refreshFood() {
        if (food == null || food.journal != journal) { show(FOOD); return; }
        if (generation != Sync.generation) catalog = new Catalog(journal.catalog());
        generation = Sync.generation;
        activeZone = journal.zone();
        shownDay = journal.today();
        food.refresh();
    }

    int favoriteFont() {
        return favorites == null ? 18 : favorites.font();
    }

    private void refreshFavorites() {
        if (!paired()) { show(SETTINGS); return; }
        if (favorites == null || favorites.journal != journal) { show(FAVORITES); return; }
        if (generation != Sync.generation) catalog = new Catalog(journal.catalog());
        generation = Sync.generation;
        activeZone = journal.zone();
        shownDay = journal.today();
        long now = System.currentTimeMillis();
        since = Journal.idleStart(journal.clock(), now, activeZone);
        updateCounter(now);
        favorites.refresh(shownDay);
    }

    private void refreshReports() {
        if (generation != Sync.generation) catalog = new Catalog(journal.catalog());
        generation = Sync.generation;
        activeZone = journal.zone();
        shownDay = journal.today();
        if (reports == null || reports.journal != journal) reports = new ReportsPage(this);
        reports.refresh();
    }

    private int label(int page) {
        if (page == CAPTURE) return R.string.cap_title;
        if (page == STATS) return R.string.stat_title;
        if (page == FAVORITES) return R.string.favorites;
        return page == QUEUE ? R.string.queue : page == FOOD ? R.string.food_tab : TABS[page];
    }

    void show(int page) {
        if (page == WEB) {
            if (food != null) food.flush();
            if (!paired()) toast(getString(R.string.server_first));
            else startActivity(new Intent(this, BrowserActivity.class));
            return;
        }
        if (tab == CAPTURE) captures.leave();
        if (food != null) { food.close(); food = null; }
        saveScratch();
        steps.detach();
        favorites = null;
        reports = null;
        scratch = null;
        counter = null;
        if (clockPanel != null) clockPanel.bind(null);
        summary = null;
        if (tab != TODAY || page != TODAY) todayQuery = "";
        todayFilter = null;
        tab = page;
        root.removeAllViews();
        LinearLayout bar = row();
        bar.setPadding(dp(15), dp(6), dp(10), dp(6));
        LinearLayout labels = column();
        boolean narrow = page == TODAY && paired() && getResources().getConfiguration().screenWidthDp < 400;
        if (narrow) bar.setPadding(dp(8),dp(6),dp(3),dp(6));
        int iconWidth = dp(narrow ? 42 : 48);
        String prefix = page == FAVORITES || page == STATS ? "" : "DTT / ";
        TextView heading = text(prefix + getString(label(page)), narrow ? 16 : 19, PAPER, true);
        heading.setSingleLine();
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(heading);
        String name = paired() ? journal.config().optString("name") : getString(R.string.no_server);
        summary = text(name, 13, LIGHT, false);
        summary.setSingleLine();
        labels.addView(summary);
        grow(bar, labels);
        if (paired() && onClockPage()) {
            Button capture = button("", DEEP, AMBER, captures::create);
            capture.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_capture, 0, 0);
            capture.setPadding(0, dp(10), 0, dp(10));
            capture.setContentDescription(getString(R.string.cap_title));
            capture.setTooltipText(getString(R.string.cap_title));
            capture.setOnLongClickListener(v -> { captures.list(); return true; });
            bar.addView(capture, iconWidth, dp(48));
            Button stats = button("", DEEP, PAPER, () -> show(STATS));
            stats.setContentDescription(getString(R.string.stat_title));
            stats.setTooltipText(getString(R.string.stat_title));
            stats.setCompoundDrawablesWithIntrinsicBounds(0, R.drawable.ic_reports, 0, 0);
            stats.setPadding(0, dp(10), 0, dp(10));
            bar.addView(stats, iconWidth, dp(48));
        }
        if (page == TODAY) {
            Button sounds = button("♫", DEEP, LIGHT, () -> startActivity(new Intent(this, SoundActivity.class)));
            sounds.setContentDescription(getString(R.string.sound_tools));
            sounds.setTooltipText(getString(R.string.sound_tools));
            sounds.setTextSize(23);
            bar.addView(sounds, iconWidth, dp(48));
        }
        if (page != FAVORITES && paired()) {
            Button star = button("★", DEEP, AMBER, () -> show(FAVORITES));
            star.setTextSize(25);
            star.setContentDescription(getString(R.string.favorites));
            star.setTooltipText(getString(R.string.favorites));
            bar.addView(star, iconWidth, dp(48));
        }
        if ((page == TODAY || page == FAVORITES) && clockPanel != null) {
            Button handoff = button("⇄", DEEP, PAPER, clockPanel::open);
            handoff.setPadding(0, 0, 0, 0);
            clockPanel.bind(handoff);
            bar.addView(handoff, iconWidth, dp(48));
        }
        if (paired()) bar.addView(button(getString(syncing ? R.string.syncing : R.string.sync), DEEP, PAPER, () -> sync(false, true)));
        root.addView(bar);
        if (page == CAPTURE && paired()) captures.toolbar();
        if (watches != null) watches.bind(onClockPage() || page == QUEUE);
        content = column();
        int width = getResources().getConfiguration().screenWidthDp;
        if (page == FAVORITES && paired()) {
            content.setBackgroundColor(PAPER);
            grow(root, content);
        } else {
            int side = Math.max(14, (width - 680) / 2);
            content.setPadding(dp(side), dp(14), dp(side), dp(18));
            ScrollView scroll = scroll(content);
            scroll.setBackgroundColor(CANVAS);
            grow(root, scroll);
        }
        LinearLayout nav = row();
        nav.setPadding(dp(4), dp(5), dp(4), dp(5));
        for (int target : NAV) {
            if (target == FOOD && !paired()) continue;
            Button b = button(getString(label(target)), target == page ? LIGHT : DEEP, target == page ? DEEP : PAPER, () -> show(target));
            b.setTextSize(width < 400 ? 12 : 13);
            b.setPadding(0, dp(4), 0, dp(4));
            grow(nav, b);
        }
        root.addView(nav);
        if (page == NOTE) notes();
        else if (page == SETTINGS || !paired()) settings.render();
        else if (page == QUEUE) editor.pending();
        else if (page == CAPTURE) captures.render();
        else if (page == STATS) refreshReports();
        else if (page == FAVORITES) {
            compact = true;
            counter = button("", AMBER, INK, editor::split);
            counter.setTooltipText(getString(R.string.add_time));
            favorites = new FavoritesPage(this, counter);
            refreshFavorites();
        }
        else if (page == FOOD) {
            generation = Sync.generation;
            activeZone = journal.zone();
            shownDay = journal.today();
            food = new FoodPage(this);
        }
        else if (page == TOPICS) editor.topics();
        else today();
    }

    private void updateCounter(long now) {
        SpannableStringBuilder label = new SpannableStringBuilder(compact ? "＋" : getString(R.string.add_time));
        label.append("\u2002\u2002");
        int start = label.length();
        label.append(Times.hms(Math.max(0, now - since) / 1000));
        int flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
        label.setSpan(new RelativeSizeSpan(compact ? 1.1f : 1.75f), start, label.length(), flags);
        label.setSpan(new TypefaceSpan("monospace"), start, label.length(), flags);
        label.setSpan(new StyleSpan(Typeface.BOLD), start, label.length(), flags);
        counter.setText(label);
    }

    private void today() {
        generation = Sync.generation;
        activeZone = journal.zone();
        shownDay = LocalDate.now(activeZone).toString();
        JSONObject day = journal.day(shownDay);
        JSONObject clock = journal.clock();
        long now = System.currentTimeMillis();
        since = Journal.idleStart(clock, now, activeZone);
        int done = 0, total = 0;
        long seconds = 0;
        for (String id : Journal.keys(day)) {
            JSONObject value = Journal.view(day.optJSONObject(id));
            if (value == null) continue;
            seconds += value.optLong("seconds");
            if (value.optInt("status") == 1) done++;
            total++;
        }
        var display = getSharedPreferences("display", 0);
        compact = display.getBoolean("compact", false);
        int pending = journal.pendingCount();
        Button toggle = button(compact ? "⌄" : "⌃", DEEP, PAPER, () -> {
            display.edit().putBoolean("compact", !compact).apply();
            show(TODAY);
        });
        toggle.setTextSize(20);
        toggle.setMinimumWidth(dp(48));
        toggle.setContentDescription(getString(compact ? R.string.expand : R.string.compact));
        if (compact) {
            LinearLayout tools = row();
            counter = button("", AMBER, INK, editor::split);
            counter.setContentDescription(getString(R.string.add_time));
            updateCounter(now);
            grow(tools, counter);
            gap(tools, 4);
            tools.addView(primary(getString(R.string.new_entry), editor::pick));
            gap(tools, 4);
            Button queue = soft("↻ " + pending, () -> show(QUEUE));
            queue.setContentDescription(getString(R.string.pending_count, pending));
            tools.addView(queue);
            gap(tools, 4);
            tools.addView(toggle);
            content.addView(tools);
            if (resumed) steps.compact(this, activeZone, LocalDate.parse(shownDay));
        } else {
            LinearLayout hero = card(content);
            hero.setBackground(shape(DEEP, 18));
            Locale locale = getResources().getConfiguration().getLocales().get(0);
            String date = LocalDate.parse(shownDay).format(DateTimeFormatter.ofPattern(getString(R.string.date_pattern), locale));
            LinearLayout heading = row();
            grow(heading, text(date, 15, LIGHT, false));
            heading.addView(toggle);
            hero.addView(heading);
            gap(hero, 5);
            TextView elapsed = text(Times.hms(seconds), 32, PAPER, true);
            elapsed.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            hero.addView(elapsed);
            hero.addView(text(getString(R.string.today_summary, total, done), 14, LIGHT, false));
            gap(hero, 14);
            counter = button("", AMBER, INK, editor::split);
            counter.setMinHeight(dp(58));
            updateCounter(now);
            hero.addView(counter, -1, -2);
            boolean muted = clock.optBoolean("muted");
            pair(hero, button(muted ? getString(R.string.unmute) : getString(R.string.mute), DEEP, LIGHT, () -> {
                IdleAlarm.mute(this, !muted);
                show(TODAY);
            }), button(getString(R.string.reset_timer), DEEP, LIGHT, this::resetClock));
            pair(content, primary(getString(R.string.new_entry), editor::pick),
                    soft(getString(R.string.pending_count, pending), () -> show(QUEUE)));
            if (resumed) steps.render(this, activeZone, LocalDate.parse(shownDay));
            JSONObject status = vault.get("sync/" + journal.profile);
            info(content, stamp(status.optLong("at")) + "  ·  " + SyncStatus.describe(this, status));
        }
        if (catalog.topics.isEmpty()) {
            if (catalog.unavailable) info(content, getString(R.string.catalog_retry) + " · " + catalog.diagnostic).setTextColor(RED);
            content.addView(soft(getString(R.string.get_topics), () -> sync(true, true)));
        } else if (total == 0) {
            info(content, getString(R.string.no_entries));
        }
        gap(content, 6);
        LinearLayout tools = row();
        LinearLayout search = column();
        todayFilter = input(search, getString(grid ? R.string.all_filter : R.string.today_filter), todayQuery, false);
        grow(tools, search);
        tools.addView(soft(getString(grid ? R.string.list_view : R.string.grid_view), this::switchView));
        content.addView(tools);
        TodayList list = new TodayList(this, day, shownDay, grid);
        watch(todayFilter, query -> {
            todayQuery = query;
            list.render(query);
        });
        list.render(todayQuery);
    }

    private void switchView() {
        grid = !grid;
        todayQuery = "";
        show(TODAY);
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event) {
        // Only consume horizontal swipes in the Today content, leaving text selection and scrolling alone.
        int action = event.getActionMasked();
        if (action == android.view.MotionEvent.ACTION_DOWN) {
            downX = event.getRawX();
            downY = event.getRawY();
            android.graphics.Rect bounds = new android.graphics.Rect();
            swiping = tab == TODAY && paired() && todayFilter != null
                    && content.getGlobalVisibleRect(bounds) && bounds.contains((int) downX, (int) downY)
                    && !(todayFilter.getGlobalVisibleRect(bounds) && bounds.contains((int) downX, (int) downY));
        } else if (swiping) {
            float dx = event.getRawX() - downX;
            float dy = Math.abs(event.getRawY() - downY);
            if (event.getPointerCount() > 1 || dy > dp(48) || action == android.view.MotionEvent.ACTION_CANCEL)
                swiping = false;
            if (action == android.view.MotionEvent.ACTION_UP && swiping && Math.abs(dx) > dp(80)
                    && Math.abs(dx) > 2 * dy && tab == TODAY && paired()) {
                swiping = false;
                android.view.MotionEvent cancel = android.view.MotionEvent.obtain(event);
                cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                switchView();
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private final Runnable save = this::saveScratch;
    void saveScratch() {
        handler.removeCallbacks(save);
        if (scratch != null) vault.put("scratch", obj("text", scratch.getText().toString()));
    }

    private void notes() {
        LinearLayout panel = card(content);
        title(panel, getString(R.string.note_title));
        info(panel, getString(R.string.note_hint));
        scratch = input(panel, getString(R.string.note_field), vault.get("scratch").optString("text"), true);
        scratch.setMinLines(5);
        scratch.setGravity(Gravity.START | Gravity.TOP);
        watch(scratch, v -> { handler.removeCallbacks(save); handler.postDelayed(save, 350); });
        pair(panel, primary(getString(R.string.save), () -> { saveScratch(); toast(getString(R.string.note_saved)); }),
                soft(getString(R.string.clear_note), () -> confirm(getString(R.string.delete_note), () -> {
                    scratch.setText("");
                    saveScratch();
                })));
        if (paired()) transfers.render();
    }

    void queueChanged() {
        if (clockPanel != null && clockPanel.shared()) clockPanel.refresh();
    }

    void foodMoved(boolean local) {
        if (tab == FOOD) {
            if (local) changed();
            else refreshFood();
        } else if (local && journal.config().optBoolean("auto")) SyncJob.schedule(this);
    }

    void topicUpdated() {
        if (tab == FOOD) refreshFood();
        else show(TOPICS);
    }

    void draftsImported() {
        if (tab == CAPTURE && captures.onList()) show(CAPTURE);
    }

    void changed() {
        queueChanged();
        boolean auto = journal.config().optBoolean("auto");
        if (auto) SyncJob.schedule(this);
        if (tab == FOOD) refreshFood();
        else if (tab == FAVORITES) refreshFavorites();
        else if (tab == CAPTURE && captures.onList()) show(CAPTURE);
        else show(TODAY);
        if (auto) sync(false, false);
    }

    void sync(boolean full, boolean manual) {
        if (syncing || !paired()) {
            if (manual) toast(getString(R.string.sync_busy));
            return;
        }
        Journal target = journal;
        syncing = true;
        if (summary != null) summary.setText(R.string.syncing);
        steps.beforeSync(this, target, skipped -> send(target, full, manual, skipped));
    }

    private void send(Journal target, boolean full, boolean manual, int skipped) {
        Sync.worker.execute(() -> {
            JSONObject message;
            try {
                message = Sync.run(target, full, manual, () -> false);
                if (skipped > 0) {
                    set(message, "skippedHealth", skipped);
                    vault.put("sync/" + target.profile, message);
                }
            } catch (Exception failure) {
                message = SyncStatus.failure(failure);
                vault.put("sync/" + target.profile, message);
                if (target.config().optBoolean("auto") && target.pendingCount() > 0) SyncJob.schedule(this);
            }
            JSONObject result = message;
            runOnUiThread(() -> {
                syncing = false;
                if (isDestroyed() || isFinishing() || target != journal) return;
                catalog = new Catalog(target.catalog());
                if (clockPanel != null && clockPanel.shared()) {
                    clockPanel.refresh();
                    long current = Journal.idleStart(journal.clock(), System.currentTimeMillis(), journal.zone());
                    if (current != since) clockChanged(current);
                }
                if (manual && resumed) toast(SyncStatus.describe(this, result));
                if (tab == TODAY || tab == QUEUE || (tab == TOPICS && manual) || tab == SETTINGS) show(tab);
                else {
                    if (summary != null) summary.setText(target.config().optString("name"));
                    if (tab == FOOD) refreshFood();
                    else if (tab == FAVORITES) refreshFavorites();
                    else if (tab == STATS) refreshReports();
                }
            });
        });
    }

    @Override public void onBackPressed() {
        if (tab == CAPTURE && captures.back()) return;
        if (reports != null && reports.back()) return;
        if (favorites != null && favorites.cancelSwap()) return;
        if (tab != homePage() && paired()) show(homePage());
        else finish();
    }
}
