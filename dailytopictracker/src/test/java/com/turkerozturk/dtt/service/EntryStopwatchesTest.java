package com.turkerozturk.dtt.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class EntryStopwatchesTest {
    @TempDir Path temporaryDirectory;

    @Test
    void checkpointsParallelTimersAndKeepsCountdownMutuallyExclusive() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + temporaryDirectory.resolve("timers.db"));
        Flyway.configure().dataSource(source).load().migrate();
        var db = new JdbcTemplate(source);
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var days = EntryTimeCreditsTest.settings(java.time.ZoneOffset.UTC, "00:00");
        var timers = new EntryStopwatches(db, new EntryTimeCredits(db, days, null), days);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'One',1),(2,'Two',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,1,0),(2,1,2,0),(3,2,1,0)");

        var countdown = UUID.randomUUID();
        tx.execute(status -> timers.reserveCountdown(countdown, 60, null));
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> timers.start(1, UUID.randomUUID(), days.cutoff())));
        timers.releaseCountdown(countdown);
        var first = UUID.randomUUID();
        var other = UUID.randomUUID();
        tx.execute(status -> timers.start(1, first, days.cutoff()));
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> timers.start(2, UUID.randomUUID(), days.cutoff())));
        tx.execute(status -> timers.start(3, other, days.cutoff()));
        assertEquals(2, timers.running().size());
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> timers.reserveCountdown(countdown, 60, null)));

        db.update("UPDATE entry_stopwatches SET credited_at = credited_at - 61000, started_at = started_at - 61000");
        tx.executeWithoutResult(status -> timers.checkpoint());
        Long firstTotal = db.queryForObject("SELECT duration_seconds FROM entries WHERE id = 1", Long.class);
        assertTrue(firstTotal >= 61);
        assertTrue(db.queryForObject("SELECT duration_seconds FROM entries WHERE id = 3", Long.class) >= 61);
        db.update("UPDATE entry_stopwatches SET credited_at = credited_at - 2500 WHERE entry_id = 1");
        var stopped = tx.execute(status -> timers.stop(first));
        assertTrue(stopped.durationSeconds() >= firstTotal + 2);
        assertNull(tx.execute(status -> timers.stop(first)).entryId());
        assertEquals(stopped.durationSeconds(), db.queryForObject("SELECT duration_seconds FROM entries WHERE id = 1", Long.class));
        assertEquals(1, timers.running().size());
        db.update("DELETE FROM entries WHERE id = 3");
        assertTrue(timers.running().isEmpty());
    }
}
