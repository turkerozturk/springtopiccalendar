package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EntryTimeCreditsTest {
    @TempDir Path directory;

    @Test
    void splitsAcrossCalendarDaysWithoutRepeatingTheStopwatchCountOrChangingStatus() {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("time.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        var db = new JdbcTemplate(ds);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        var zone = ZoneId.of("Europe/Istanbul");
        var tomorrow = LocalDate.of(2026, 12, 10);
        long boundary = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli();
        long today = tomorrow.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,?,2)", today);
        var credits = new EntryTimeCredits(db, settings(zone, "00:00"), new TopicService() {
            @Override public void updateTopicStatus(Long id) { assertEquals(1L, id); }
        });
        long started = boundary - 3000;

        credits.credit(1, started, List.of(new EntryTimeCredits.Interval(started, boundary + 2000)), 5, "run");
        assertEquals(new EntryTimeCredits.Totals(3L, 1), credits.totals(1));
        long next = db.queryForObject("SELECT id FROM entries WHERE date_millis_ymd=?", Long.class, boundary);
        assertEquals(new EntryTimeCredits.Totals(2L, 1), credits.totals(next));
        credits.credit(1, started, List.of(new EntryTimeCredits.Interval(boundary + 2000, boundary + 6000)), 4, "run");
        assertEquals(new EntryTimeCredits.Totals(6L, 1), credits.totals(next));

        assertEquals(1, db.queryForObject("SELECT count(*) FROM entry_time_intervals WHERE entry_id=?", Integer.class, next));
        assertEquals(boundary + 6000, db.queryForObject("SELECT ended_at FROM entry_time_intervals WHERE entry_id=?", Long.class, next));

        // A paused countdown adds each day once even when it has several active intervals.
        credits.credit(1, started, List.of(new EntryTimeCredits.Interval(started, boundary),
                new EntryTimeCredits.Interval(boundary + 8000, boundary + 10_000)), 5, null);
        assertEquals(new EntryTimeCredits.Totals(6L, 2), credits.totals(1));
        assertEquals(new EntryTimeCredits.Totals(8L, 2), credits.totals(next));
        assertEquals(List.of(2, 0), db.queryForList("SELECT status FROM entries ORDER BY date_millis_ymd", Integer.class));

        credits.credit(1, boundary, List.of(new EntryTimeCredits.Interval(boundary, boundary + 2000)), 2, null);
        assertEquals(new EntryTimeCredits.Totals(8L, 3), credits.totals(1));
    }

    @Test
    void customBoundarySplitsIdleAcrossTheActualDatesAndKeepsExistingEntryData() {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("custom.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        var db = new JdbcTemplate(ds);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        var zone = ZoneId.of("Europe/Istanbul");
        var days = settings(zone, "14:15");
        var date = LocalDate.of(2026, 12, 12);
        long boundary = days.current().start(date);
        long target = date.atStartOfDay(zone).toInstant().toEpochMilli();
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds,duration_count) VALUES (1,1,?,2,10,1)", target);
        db.update("INSERT INTO notes(id,entry_id,content) VALUES (1,1,'keep')");
        var credits = new EntryTimeCredits(db, days, new TopicService() {
            @Override public void updateTopicStatus(Long id) { assertEquals(1L, id); }
        });

        var idle = new IdleClock.Claim(boundary - 2000, boundary + 3000);
        assertTrue(days.current().crosses(idle.since(), idle.through()));
        assertFalse(days.current().crosses(idle.since(), boundary));
        credits.creditIdle(1, 1, idle, 5);
        long previous = db.queryForObject("SELECT id FROM entries WHERE date_millis_ymd < ?", Long.class, target);
        assertEquals(new EntryTimeCredits.Totals(2L, 1), credits.totals(previous));
        assertEquals(new EntryTimeCredits.Totals(13L, 2), credits.totals(1));
        assertEquals(2, db.queryForObject("SELECT status FROM entries WHERE id=1", Integer.class));
        assertEquals("keep", db.queryForObject("SELECT content FROM notes WHERE entry_id=1", String.class));

        // A countdown started on the calendar date before the test boundary uses the same two logical dates.
        credits.credit(1, idle.since(), List.of(new EntryTimeCredits.Interval(idle.since(), idle.through())), 5, null);
        assertEquals(new EntryTimeCredits.Totals(4L, 2), credits.totals(previous));
        assertEquals(new EntryTimeCredits.Totals(16L, 3), credits.totals(1));

        // An in-place idle save must publish the new total and entry id for each affected date.
        var updates = credits.creditIdleDays(1, new IdleClock.Claim(boundary - 1000, boundary + 2000), days.current());
        assertEquals(List.of(new EntryTimeCredits.Credit(previous, 1, date.minusDays(1), 5L, 3),
                new EntryTimeCredits.Credit(1, 1, date, 18L, 4)), updates);
    }

    static TimerDaySettings settings(ZoneId zone, String cutoff) {
        return new TimerDaySettings(new SettingHelper(null, null) {
            @Override public String get(String key, String fallback) { return cutoff; }
        }, null, new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return zone; }
        });
    }
}
