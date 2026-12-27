package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.service.SharedStopwatches.Command;
import com.turkerozturk.dtt.service.SharedStopwatches.State;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;
import static org.junit.jupiter.api.Assertions.*;

class SharedStopwatchesTest {
    @TempDir Path dir;
    private static final String ZONE = "Europe/Istanbul";
    private static final long START = LocalDate.of(2024, 3, 3).atStartOfDay(ZoneId.of(ZONE)).toInstant().toEpochMilli();
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private EntryStopwatches web;
    private IdleClock idle;
    private SharedStopwatches phones;
    private String database;

    @BeforeEach void setup() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("timers.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var days = EntryTimeCreditsTest.settings(ZoneId.of(ZONE), "00:00");
        var credits = new EntryTimeCredits(db, days, new TopicService() {
            @Override public void updateTopicStatus(Long id) {}
        });
        web = new EntryStopwatches(db, credits, days);
        phones = new SharedStopwatches(db, web, credits, days);
        idle = new IdleClock(db, days);
        database = db.queryForObject("SELECT database_id FROM mobile_identity", String.class);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'G',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'C',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Walk',1),(2,'Book',1),(3,'Laundry',1)");
        db.update("UPDATE idle_clock SET idle_since=?", START);
    }

    private State apply(Command c) { return tx.execute(s -> phones.change(database, c)); }

    private Command run(UUID id, long topic, long start, Long stop, boolean create) {
        return new Command(id, topic, start, stop, create, true, true, ZONE, "00:00", System.currentTimeMillis());
    }

    @Test void concurrentRunsDoNotConsumeSharedIdleAndCoverageCountsEachSecondOnce() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();
        apply(run(a, 1, START, null, true));
        apply(run(b, 2, START + 4000, null, true));
        apply(run(c, 3, START + 3000, null, true));
        assertEquals(3, web.running().size());
        tx.executeWithoutResult(s -> web.checkpoint());
        assertEquals(0L, idle.snapshot().recordedUntil());
        apply(run(a, 1, START, START + 10000, false));
        apply(run(b, 2, START + 4000, START + 12000, false));
        apply(run(c, 3, START + 3000, START + 9000, false));
        assertEquals(List.of(10L, 8L, 6L), db.queryForList("SELECT duration_seconds FROM entries ORDER BY topic_id", Long.class));
        assertEquals(12, new TimeCoverage(db).recordedSeconds(db.queryForList("SELECT id FROM entries", Long.class)).orElseThrow());
        assertTrue(idle.snapshot().available());
        assertEquals(START, idle.snapshot().since());
        assertEquals(0, idle.snapshot().recordedUntil());
        assertTrue(tx.execute(s -> idle.creditMobile(START, START + 11000, true)).booleanValue());
        assertEquals(START + 11000, idle.snapshot().since());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
    }

    @Test void offlinePairSplitsOnceAtItsOriginalCutoffEvenOnRetry() {
        long start = START + 3600_000 - 2000;
        var pair = new Command(UUID.randomUUID(), 1, start, start + 7000, true, true, true, ZONE, "01:00", System.currentTimeMillis());
        assertTrue(apply(pair).running().isEmpty());
        assertTrue(apply(pair).alreadyStopped());
        assertEquals(List.of(2, 5), db.queryForList("SELECT duration_seconds FROM entries ORDER BY date_millis_ymd", Integer.class));
        assertEquals(List.of(1, 1), db.queryForList("SELECT duration_count FROM entries", Integer.class));
        assertThrows(ResponseStatusException.class, () -> apply(run(UUID.randomUUID(), 1, start, start + 9000, true)));
        assertThrows(ResponseStatusException.class, () -> phones.change("wrong", pair));
        assertEquals(START, idle.snapshot().since());
    }

    @Test void phoneCanFinishWebRunAndStaleStopDoesNotAffectNextRun() {
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,?,2)", START);
        UUID a = UUID.randomUUID();
        web.start(1, a, LocalTime.MIDNIGHT, true, true);
        db.update("UPDATE entry_stopwatches SET started_at=?,credited_at=?", START, START);
        var stop = run(a, 1, START, START + 91000, false);
        assertTrue(apply(stop).running().isEmpty());
        assertEquals(91, db.queryForObject("SELECT duration_seconds FROM entries", Integer.class));
        assertEquals(2, db.queryForObject("SELECT status FROM entries", Integer.class));
        UUID b = UUID.randomUUID();
        web.start(1, b, LocalTime.MIDNIGHT, false, true);
        assertTrue(apply(stop).alreadyStopped());
        assertEquals(b.toString(), web.running().get(0).runId());
    }

    @Test void browserStopAndLostStartReplyCannotResurrectOrDoubleCredit() {
        long start = System.currentTimeMillis() - 65000;
        UUID id = UUID.randomUUID();
        var request = run(id, 1, start, null, true);
        apply(request);
        assertEquals(1, apply(request).running().size());
        assertThrows(ResponseStatusException.class, () -> apply(run(UUID.randomUUID(), 1, start, null, true)));
        tx.executeWithoutResult(t -> web.stop(id));
        var seconds = db.queryForObject("SELECT sum(duration_seconds) FROM entries", Long.class);
        assertTrue(seconds >= 65);
        assertTrue(apply(request).alreadyStopped());
        assertTrue(apply(run(id, 1, start, start + 12000, false)).alreadyStopped());
        assertEquals(seconds, db.queryForObject("SELECT sum(duration_seconds) FROM entries", Long.class));
        assertTrue(web.running().isEmpty());
    }

    @Test void failureRollsBackBothEntryAndReceiptAndModesRemainDistinct() {
        var run = run(UUID.randomUUID(), 1, START, null, true);
        tx.executeWithoutResult(s -> { apply(run); s.setRollbackOnly(); });
        assertTrue(web.running().isEmpty());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entries", Integer.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM mobile_receipts", Integer.class));
        long now = System.currentTimeMillis();
        UUID id = UUID.randomUUID();
        apply(new Command(id, 1, now, null, true, false, false, ZONE, "", now));
        assertNull(idle.snapshot().since());
        var active = web.running().get(0);
        apply(new Command(id, 1, active.startedAt(), System.currentTimeMillis(), false, false, false, ZONE, "", System.currentTimeMillis()));
        assertNotNull(idle.snapshot().since());
        var passive = new Command(UUID.randomUUID(), 2, START, null, true, true, false, ZONE, "", now);
        apply(passive);
        web.stop(passive.runId());
        assertNull(db.queryForObject("SELECT duration_seconds FROM entries WHERE topic_id=2", Long.class));
    }

    @Test void migrationPreservesActiveAndDisplayOnlyModesAndOldIntervals() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("upgrade.db"));
        Flyway.configure().target("63").dataSource(source).load().migrate();
        var old = new JdbcTemplate(source);
        old.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'G',0,'#ffffff')");
        old.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'C',1)");
        old.update("INSERT INTO topics(id,name,category_id) VALUES (1,'One',1),(2,'Two',1)");
        old.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(1,1,?,1),(2,2,?,1)", START, START);
        old.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES (1,?,?)", START, START + 1000);
        old.update("""
            INSERT INTO entry_stopwatches(run_id,entry_id,topic_id,started_at,credited_at,keep_idle)
            VALUES('a',1,1,?,?,0),('b',2,2,?,?,1)
            """, START, START, START, START);
        Flyway.configure().dataSource(source).load().migrate();
        var running = new EntryStopwatches(old, null, null).running();
        assertEquals(2, running.size());
        assertFalse(running.get(0).keepIdle());
        assertTrue(running.get(1).keepIdle());
        assertTrue(running.stream().noneMatch(EntryStopwatches.Running::parallel));
        assertEquals(0, old.queryForObject("SELECT parallel FROM entry_time_intervals", Integer.class));
    }

    @Test void splitKeepsParallelPartsIndependentAndCountdownCanRunForAnotherEntry() {
        var plan = EntrySplitPlan.create(5, List.of(new EntryTimeCredits.Interval(START, START + 5000, true)),
                0, 1, List.of(2L));
        assertTrue(plan.retained().stream().allMatch(EntryTimeCredits.Interval::parallel));
        assertTrue(plan.shares().get(0).get(0).parallel());
        var run = apply(run(UUID.randomUUID(), 1, START, null, true)).running().get(0);
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(20,2,?,1)", START);
        assertThrows(ResponseStatusException.class, () -> web.reserveCountdown(UUID.randomUUID(), 20, run.entryId()));
        UUID countdown = UUID.randomUUID();
        assertTrue(web.reserveCountdown(countdown, 20, 20L) > System.currentTimeMillis());
        assertEquals(2, apply(run(UUID.randomUUID(), 3, START, null, true)).running().size());
        web.releaseCountdown(countdown);
    }
}
