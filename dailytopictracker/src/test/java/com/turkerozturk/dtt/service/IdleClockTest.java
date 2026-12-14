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

class IdleClockTest {
    @TempDir Path directory;

    @Test
    void followsBothTimerTypesAndClaimsOneIntervalOnlyOnce() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("idle.db"));
        Flyway.configure().dataSource(source).target("51").load().migrate();
        var db = new JdbcTemplate(source);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'A',1), (2,'B',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,1000,0), (2,2,1000,0)");
        var days = EntryTimeCreditsTest.settings(java.time.ZoneOffset.UTC, "00:00");
        var timers = new EntryStopwatches(db, new EntryTimeCredits(db, days, null), days);
        var existing = UUID.randomUUID();
        db.update("INSERT INTO countdown_reservation(id,run_id,expires_at) VALUES (1,?,?)",
                existing.toString(), System.currentTimeMillis() + 90_000);

        Flyway.configure().dataSource(source).load().migrate();
        var idle = new IdleClock(db, days);
        assertNull(idle.state().since());
        timers.releaseCountdown(existing);
        assertNotNull(idle.state().since());

        long beforeStopwatch = System.currentTimeMillis() - 10_000;
        db.update("UPDATE idle_clock SET idle_since = ?", beforeStopwatch);
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        timers.start(1, first, days.cutoff());
        timers.start(2, second, days.cutoff());
        assertNull(idle.state().since());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
        assertEquals(beforeStopwatch, db.queryForObject("SELECT started_at FROM idle_time_history", Long.class));
        timers.stop(first);
        assertNull(idle.state().since());
        timers.stop(second);
        assertNotNull(idle.state().since());

        long beforeCountdown = System.currentTimeMillis() - 20_000;
        db.update("UPDATE idle_clock SET idle_since = ?", beforeCountdown);
        long deadline = timers.reserveCountdown(existing, 90, null);
        timers.reserveCountdown(existing, 90, null);
        assertNull(idle.state().since());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
        assertEquals(beforeCountdown, db.queryForObject(
                "SELECT started_at FROM idle_time_history ORDER BY id DESC LIMIT 1", Long.class));
        long elapsedDeadline = deadline - 100_000;
        db.update("UPDATE countdown_reservation SET expires_at = ? WHERE run_id = ?", elapsedDeadline, existing.toString());
        assertEquals(elapsedDeadline, idle.state().since());
        timers.releaseCountdown(existing);
        assertEquals(elapsedDeadline, idle.state().since());

        var claim = new IdleClock.Claim(elapsedDeadline, elapsedDeadline + 5000);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(source));
        transaction.executeWithoutResult(status -> {
            assertEquals(5, idle.claim(claim));
            status.setRollbackOnly();
        });
        assertEquals(elapsedDeadline, idle.state().since());
        long credited = transaction.execute(status -> idle.claim(claim));
        assertEquals(5L, credited);
        assertEquals(claim.through(), idle.state().since());
        assertThrows(ResponseStatusException.class, () -> transaction.execute(status -> idle.claim(claim)));

        idle.remember(2L);
        assertEquals(new IdleClock.Target(2, "B"), idle.state().lastTarget());
        db.update("DELETE FROM entries WHERE topic_id = 2");
        db.update("DELETE FROM topics WHERE id = 2");
        assertFalse(idle.isLastTarget(2));
        assertNull(idle.state().lastTarget());
    }
}
