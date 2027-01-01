package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CoverageTableTest {
    private final DayBoundary day = new DayBoundary(ZoneId.of("Europe/Istanbul"), LocalTime.of(4, 0));
    private final LocalDate date = LocalDate.of(2026, 12, 30);
    private final long midnight = date.atStartOfDay(day.zone()).toInstant().toEpochMilli();
    private final long start = day.start(date);
    private JdbcTemplate db;
    private CoverageTable table;

    @BeforeEach
    void setup(@TempDir Path dir) {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("coverage.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        table = new CoverageTable(db, new TopicTagService(new NamedParameterJdbcTemplate(db), "tr"));
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Ev',1),(2,'İş',1)");
    }

    private void entry(int id, Integer seconds, long stamp) {
        db.update("INSERT INTO topics(id,name,category_id) VALUES(?,?,1)", id, "Topic " + id);
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds) VALUES(?,?,?,1,?)",
                id, id, midnight, seconds);
        db.update("UPDATE entries_audit SET occurred_at_ms=? WHERE entry_id=? AND operation='INSERT'", stamp, id);
    }

    @Test
    void upgradePreservesOldAuditAndAdjacentIdleTimes(@TempDir Path dir) {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("before.db"));
        Flyway.configure().dataSource(source).target("65").load().migrate();
        db = new JdbcTemplate(source);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Ev',1)");
        entry(1, 1223, start);
        entry(2, 0, start + 80000);
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES(1,?,?),(1,?,?)",
                start, start+900000, start+900000, start+1223000);
        Flyway.configure().dataSource(source).load().migrate();
        var upgraded = new CoverageTable(db, new TopicTagService(new NamedParameterJdbcTemplate(db), "tr"));
        var rows = upgraded.rows(date, day, new TimeCoverage(db).report(date, day));
        assertEquals(900, rows.get(0).seconds());
        assertEquals("04:01:20", rows.get(1).start());
        assertFalse(rows.get(1).device());
        assertEquals(323, rows.get(2).seconds());
    }

    @Test
    void pointsUseInsertionAndNeverCutAnIntervalOrGap() {
        entry(1, 60, start);
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES(1,?,?)",
                start + 60000, start + 120000);
        entry(2, null, start + 75000);
        db.update("UPDATE entries SET status=0 WHERE id=2");
        entry(3, 0, start);
        entry(4, 0, day.start(date.plusDays(1)) - 3 * 3600000);
        entry(5, 120, start); // manual duration without a known interval
        entry(6, 0, start);
        db.update("UPDATE entries SET date_millis_ymd=? WHERE id=6", midnight + 86400000);

        var report = new TimeCoverage(db).report(date, day);
        var rows = table.rows(date, day, report);
        assertEquals(60, report.recordedSeconds());
        assertEquals(86340, report.unrecordedSeconds());
        assertEquals(Arrays.asList(null, 3L, 1L, 2L, null, 4L), rows.stream().map(CoverageTable.Row::entryId).toList());
        assertEquals(List.of("04:00:00", "04:01:15", "01:00:00"),
                rows.stream().filter(CoverageTable.Row::point).map(CoverageTable.Row::start).toList());
        assertEquals(report.rows().stream().map(TimeCoverage.Row::startMs).toList(),
                rows.stream().filter(r -> !r.point()).map(CoverageTable.Row::startMs).toList());
    }

    @Test
    void unknownAndLateInsertsStayOnAssignedDayWithoutChartPositions() {
        entry(1, 0, start);
        db.update("DELETE FROM entries_audit WHERE entry_id=1");
        entry(2, 0, day.start(date.plusDays(1)));
        var rows = table.rows(date, day, new TimeCoverage(db).report(date, day));
        assertEquals(3, rows.size());
        assertEquals("2026-12-31 04:00:00", rows.get(1).start());
        assertNull(rows.get(1).startMs());
        assertNull(rows.get(2).start());
        assertNull(rows.get(2).startMs());
        assertTrue(rows.get(2).point());
    }

    @Test
    void categoryEditChecksEntryOwnerAndOriginalCategoryAndPreservesTags() {
        entry(1, 0, start);
        entry(2, 0, start);
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES(1,'şarj')");
        assertEquals(2, table.categories().size());
        assertFalse(table.move(1, 2, 1L, 2));
        assertFalse(table.move(1, 1, 1L, 99));
        assertTrue(table.move(1, 1, 1L, 2));
        assertFalse(table.move(1, 1, 1L, 1));
        var rows = table.rows(date, day, new TimeCoverage(db).report(date, day));
        assertEquals(2L, rows.get(1).categoryId());
        assertEquals(1L, rows.get(2).categoryId());
        assertEquals(List.of("Ev", "şarj"), rows.get(1).tags());
    }

    @Test void deviceTimeWinsOverNextDaySyncUntilTheEntryGetsClockTime() {
        entry(1, 0, day.start(date.plusDays(1)));
        db.update("UPDATE entries SET device_created_at_ms=? WHERE id=1",start+10000);
        var coverage = new TimeCoverage(db);
        var point = table.rows(date, day, coverage.report(date, day)).get(1);
        assertTrue(point.device());
        assertEquals("04:00:10", point.start());
        assertEquals("2026-12-31 04:00:00", point.synced());
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES(1,?,?)",start,start+60000);
        db.update("UPDATE entries SET duration_seconds=60 WHERE id=1");
        var rows = table.rows(date, day, coverage.report(date, day));
        assertEquals(2, rows.size());
        assertFalse(rows.get(0).point());
        assertEquals(60, rows.get(0).seconds());
    }
}
