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
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoverageGapTest {
    @Test
    void reservationCutsOnlyTheChosenTimeAndRollsBackWithTheEntry(@TempDir Path dir) {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("coverage.db"));
        Flyway.configure().dataSource(source).load().migrate();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
        var db = new JdbcTemplate(source);
        var days = EntryTimeCreditsTest.settings(ZoneOffset.UTC, "04:00");
        var idle = new IdleClock(db, days);
        var credits = new EntryTimeCredits(db, days, null);
        var day = LocalDate.of(2020, 7, 1);
        long t = days.current().start(day);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES(1,'Cleaning',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds) VALUES(1,1,?,1,60)",
                day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        db.update("UPDATE idle_clock SET idle_since=?", t + 60000);
        db.update("INSERT INTO idle_time_history(started_at,ended_at) VALUES (?,?)", t, t + 50000);

        var selected = new IdleClock.Claim(t + 12000, t + 36000);
        tx.executeWithoutResult(status -> {
            var period = idle.claimGap(day, selected.since(), selected.through());
            credits.creditIdleDays(1, selected, period);
            status.setRollbackOnly();
        });
        assertEquals(60, credits.totals(1).durationSeconds());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
        tx.executeWithoutResult(status -> credits.creditIdleDays(1, selected,
                idle.claimGap(day, selected.since(), selected.through())));
        assertEquals(84, credits.totals(1).durationSeconds());
        assertEquals(1, db.queryForObject("SELECT status FROM entries WHERE id=1", Integer.class));
        assertEquals(List.of(12000L, 14000L), db.queryForList(
                "SELECT ended_at-started_at FROM idle_time_history WHERE assigned_at IS NULL ORDER BY started_at", Long.class));
        assertEquals(24, new TimeCoverage(db).report(day, days.current()).recordedSeconds());
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> idle.claimGap(day, t, t + 15000)));
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> idle.claimGap(day, t - 1000, t)));
        assertThrows(ResponseStatusException.class, () -> tx.execute(status -> idle.claimGap(day, t, t + 999)));
        tx.executeWithoutResult(status -> idle.claimGap(day, t + 70000, t + 90000));
        assertEquals(t + 90000, idle.state().since());
        assertEquals(10000, db.queryForObject("SELECT ended_at-started_at FROM idle_time_history WHERE started_at=?",
                Integer.class, t + 60000));
    }
}
