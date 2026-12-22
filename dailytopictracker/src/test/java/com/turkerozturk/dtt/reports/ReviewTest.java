package com.turkerozturk.dtt.reports;

import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import com.turkerozturk.dtt.reports.HistoryPatterns.Mode;
import com.turkerozturk.dtt.reports.HistoryPatterns.Rates;
import com.turkerozturk.dtt.reports.HistoryPatterns.Rule;
import com.turkerozturk.dtt.service.TimeCoverage;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.math.BigInteger;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReviewTest {
    private static final DayBoundary DAYS = new DayBoundary(ZoneId.of("Europe/Istanbul"), LocalTime.MIDNIGHT);
    private static final LocalDate MONDAY = LocalDate.of(2026, 12, 21);
    private static final long HOUR = 3_600_000;
    private JdbcTemplate db;

    @BeforeEach
    void prepare(@TempDir Path directory) {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("reports.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Home',0,'#ddeeff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Household',1)");
        for (int id = 1; id <= 6; id++) {
            db.update("INSERT INTO topics(id,name,category_id) VALUES (?,?,1)", id, "Topic " + id);
        }
    }

    private long add(int topic, LocalDate date, int status, int seconds) {
        return db.queryForObject("""
                INSERT INTO entries(topic_id,date_millis_ymd,status,duration_seconds)
                VALUES (?,?,?,?) RETURNING id
                """, Long.class, topic, DAYS.start(date), status, seconds);
    }

    private void interval(long id, long start, long end) {
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES (?,?,?)", id, start, end);
    }

    private WeeklyReview.Report review() {
        var tuesday = MONDAY.plusDays(1);
        return new WeeklyReview(db, new TimeCoverage(db)).build(tuesday, DAYS, DAYS.start(tuesday) + 4 * HOUR, "dinlenme");
    }

    @Test
    void comparesOnlyMatchingWeekdaysAndSeparatesOverlappingTimeFromActualGaps() {
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES (1,'dinlenme')");
        add(1, MONDAY.minusDays(7), 1, 5400);
        add(2, MONDAY.minusDays(6), 0, 600);
        add(2, MONDAY.minusDays(5), 1, 18000);
        long start = DAYS.start(MONDAY);
        interval(add(1, MONDAY, 1, 3600), start, start + HOUR);
        interval(add(2, MONDAY, 0, 3600), start + HOUR / 2, start + 3 * HOUR / 2);
        add(3, MONDAY.plusDays(1), 1, 0);
        add(4, MONDAY.plusDays(1), 0, 900);
        add(3, MONDAY.plusDays(2), 1, 3600);
        var report = review();
        assertTrue(report.partial());
        assertEquals(MONDAY, report.start());
        assertEquals(new WeeklyReview.Amount(BigInteger.valueOf(6000), 1), report.total().before());
        assertEquals(new WeeklyReview.Amount(BigInteger.valueOf(8100), 2), report.total().current());
        assertEquals(BigInteger.valueOf(3600), report.rest().current().seconds());
        assertEquals(1, report.drop().topic().id());
        assertEquals(2, report.rise().topic().id());
        assertEquals(2, report.days().size());
        assertEquals(5400, report.days().get(0).known());
        assertEquals(4 * 3600, report.days().get(1).gap());
        assertEquals(28 * 3600 - 5400, report.gaps());
    }

    @Test
    void skipsAreDistinctByDayAndNewActivityResetsTheStreak() {
        for (int i : List.of(0, 1, 2)) add(1, MONDAY.minusDays(i), 2, 0);
        for (int i : List.of(0, 1, 2, 3)) {
            var day = MONDAY.minusDays(i).toString();
            db.update("INSERT INTO game_days(day) VALUES (?)", day);
            db.update("INSERT INTO game_turns(day,topic_id,state) VALUES (?,1,'SKIPPED'), (?,2,'SKIPPED')", day, day);
        }
        add(2, MONDAY.minusDays(1), 0, 1);
        for (int id = 3; id <= 6; id++) add(id, MONDAY.minusYears(1), 1, 0);
        db.update("UPDATE topics SET move_purpose='AVOID' WHERE id=4");
        db.update("UPDATE topics SET move_purpose='EVENT' WHERE id=5");
        db.update("UPDATE topics SET end_date_millis_ymd=? WHERE id=6", DAYS.start(MONDAY.minusDays(8)));
        var report = review();
        assertEquals(List.of(1L), report.unstarted().stream().map(x -> x.topic().id()).toList());
        assertEquals(1, report.repeated().size());
        assertEquals(4, report.repeated().get(0).days());
        assertEquals(List.of(3L), report.dormant().stream().map(x -> x.topic().id()).toList());
        assertNull(report.rise());
        assertNull(report.drop());
    }

    @Test
    void comparesCalendarOffsetsOnlyWhenBothDatesHaveEvidenceAndGroupsByAnchorMonth() {
        var start = LocalDate.of(2026, 10, 30);
        add(1, start, 1, 0);
        add(2, start.plusDays(1), 1, 0);
        add(3, start.plusDays(2), 0, 45);
        add(1, start.plusDays(3), 2, 0);
        add(2, start.plusDays(4), 1, 0);
        add(1, start.plusDays(5), 1, 0);
        var result = new HistoryPatterns(db).compare(new Rule(1, Mode.DONE, 1), new Rule(2, Mode.ACTIVITY, 1),
                start, start.plusDays(4), 1, 99, DAYS.zone());
        assertEquals(new Rates(1, 0, 3, 2), result.comparisons().get(0).rates());
        var next = result.comparisons().get(1);
        assertEquals(new Rates(1, 1, 1, 0), next.rates());
        assertEquals(2, next.excluded());
        assertEquals("+100.0 pp", next.rates().difference());
        assertTrue(next.rates().small());
        var third = result.comparisons().get(2);
        assertEquals(new Rates(0, 0, 1, 1), third.rates());
        assertEquals("—", third.rates().difference());
        assertEquals(YearMonth.of(2026, 10), result.monthly().get(0).month());
        assertEquals(1, result.page());
        assertEquals(2, result.samples().size());
        assertEquals(start.plusDays(1), result.samples().get(0).anchor());
    }

    @Test
    void eveningRequiresAnIntervalAfterNineAndAManualDurationCanMeetTheMinuteThreshold() {
        long start = DAYS.start(MONDAY);
        interval(add(1, MONDAY, 0, 3600), start + 20 * HOUR, start + 21 * HOUR);
        interval(add(1, MONDAY.plusDays(1), 0, 7200), start + 47 * HOUR, start + 49 * HOUR);
        add(1, MONDAY.plusDays(2), 1, 7200);
        add(2, MONDAY.plusDays(1), 0, 900);
        add(2, MONDAY.plusDays(2), 1, 899);
        var result = new HistoryPatterns(db).compare(new Rule(1, Mode.EVENING, 1), new Rule(2, Mode.MINUTES, 15),
                MONDAY, MONDAY.plusDays(2), 0, 1, DAYS.zone());
        assertEquals(new Rates(1, 1, 2, 0), result.comparisons().get(0).rates());
        assertEquals(new Rates(0, 0, 0, 0), result.comparisons().get(2).rates());
    }
}
