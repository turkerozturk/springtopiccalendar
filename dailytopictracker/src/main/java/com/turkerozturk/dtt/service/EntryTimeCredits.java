package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EntryTimeCredits {
    private final JdbcTemplate db;
    private final TimerDaySettings days;
    private final TopicService topics;

    public record Interval(long start, long end, boolean parallel) {
        public Interval(long start, long end) { this(start, end, false); }
    }
    public record Totals(Long durationSeconds, long durationCount) {}
    private static class DayCredit {
        long seconds;
        final List<Interval> intervals = new ArrayList<>();
    }

    private record Anchor(long topicId, LocalDate date) {}

    public Totals totals(long id) {
        return db.queryForObject("SELECT duration_seconds,duration_count FROM entries WHERE id=?",
                (rs, i) -> {
                    long seconds = rs.getLong(1);
                    Long duration = rs.wasNull() ? null : seconds;
                    return new Totals(duration, rs.getLong(2));
                }, id);
    }

    public void credit(long entryId, long startedAt, List<Interval> intervals, long seconds, String stopwatch) {
        credit(entryId, startedAt, intervals, seconds, stopwatch, days.current());
    }

    void credit(long entryId, long startedAt, List<Interval> intervals, long seconds, String stopwatch, DayBoundary period) {
        if (intervals.isEmpty()) {
            add(entryId, seconds, stopwatch);
            return;
        }
        var anchor = db.queryForObject("SELECT topic_id,date_millis_ymd FROM entries WHERE id=?",
                (rs, i) -> {
                    long timestamp = rs.getLong(2);
                    return new Anchor(rs.getLong(1), rs.wasNull() ? null : period.calendarDate(timestamp));
                }, entryId);
        var first = period.date(startedAt);
        // When an explicitly backdated entry starts a run, advance from its date as the timer days elapse.
        long offset = anchor.date() == null || anchor.date().equals(period.calendarDate(startedAt))
                ? 0 : ChronoUnit.DAYS.between(first, anchor.date());
        var parts = allocate(intervals, period);
        boolean created = false;
        for (var piece : parts.entrySet()) {
            LocalDate date = piece.getKey().plusDays(offset);
            if (date.equals(anchor.date())) {
                saveCredit(entryId, piece.getValue(), stopwatch);
            } else {
                created |= creditDay(anchor.topicId(), date, piece.getValue(), stopwatch, period).created();
            }
        }
        if (created) topics.updateTopicStatus(anchor.topicId());
    }

    public void creditIdle(long entryId, long topicId, IdleClock.Claim claim, long seconds) {
        var period = days.current();
        if (!period.crosses(claim.since(), claim.through())) {
            var part = new DayCredit();
            part.seconds = seconds;
            part.intervals.add(new Interval(claim.since(), claim.through()));
            saveCredit(entryId, part, null);
            return;
        }
        creditIdleDays(topicId, claim, period);
    }

    public record Credit(long entryId, long topicId, LocalDate date, Long durationSeconds, long durationCount) {}

    public List<Credit> creditIdleDays(long topicId, IdleClock.Claim claim, DayBoundary period) {
        var parts = allocate(List.of(new Interval(claim.since(), claim.through())), period);
        var result = new ArrayList<Credit>();
        boolean created = false;
        for (var piece : parts.entrySet()) {
            var target = creditDay(topicId, piece.getKey(), piece.getValue(), null, period);
            created |= target.created();
            var saved = totals(target.id());
            result.add(new Credit(target.id(), topicId, piece.getKey(), saved.durationSeconds(), saved.durationCount()));
        }
        if (created) topics.updateTopicStatus(topicId);
        return List.copyOf(result);
    }

    private DayEntry creditDay(long topicId, LocalDate date, DayCredit credit, String stopwatch, DayBoundary period) {
        var target = dayEntry(topicId, date, period.zone(), false);
        saveCredit(target.id(), credit, stopwatch);
        return target;
    }

    long timerEntry(long topic, long start, DayBoundary period) {
        var day = dayEntry(topic, period.date(start), period.zone(), false);
        if (day.created()) topics.updateTopicStatus(topic);
        return day.id();
    }

    record DayEntry(long id, boolean created) {}

    DayEntry dayEntry(long topicId, LocalDate date, ZoneId zone, boolean done) {
        long start = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var found = db.queryForList("""
                SELECT id FROM entries WHERE topic_id=? AND date_millis_ymd>=? AND date_millis_ymd<?
                ORDER BY date_millis_ymd,id LIMIT 1
                """, Long.class, topicId, start, end);
        long id = found.isEmpty() ? db.queryForObject("""
                INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES (?,?,?) RETURNING id
                """, Long.class, topicId, start, done ? 1 : 0) : found.get(0);
        return new DayEntry(id, found.isEmpty());
    }

    private static Map<LocalDate, DayCredit> allocate(List<Interval> intervals, DayBoundary period) {
        var parts = new LinkedHashMap<LocalDate, DayCredit>();
        long elapsed = 0;
        for (var interval : intervals) {
            long from = interval.start();
            while (from < interval.end()) {
                var day = period.date(from);
                long until = Math.min(interval.end(), period.start(day.plusDays(1)));
                long previous = elapsed / 1000;
                elapsed += until - from;
                long seconds = elapsed / 1000 - previous;
                var credit = parts.computeIfAbsent(day, ignored -> new DayCredit());
                credit.seconds += seconds;
                credit.intervals.add(new Interval(from, until, interval.parallel()));
                from = until;
            }
        }
        parts.values().removeIf(credit -> credit.seconds == 0);
        return parts;
    }

    private void saveCredit(long id, DayCredit credit, String stopwatch) {
        add(id, credit.seconds, stopwatch);
        if (stopwatch == null) {
            storeIntervals(id, credit.intervals);
            return;
        }
        // A checkpoint is not another time addition. Never join two distinct idle claims or runs.
        for (Interval span : credit.intervals) {
            int extended = db.update("""
                    UPDATE entry_time_intervals SET ended_at=?
                    WHERE entry_id=? AND stopwatch_run=? AND ended_at=? AND parallel=?
                    """, span.end(), id, stopwatch, span.start(), span.parallel());
            if (extended == 0) db.update("""
                    INSERT INTO entry_time_intervals(entry_id,started_at,ended_at,parallel,stopwatch_run)
                    VALUES(?,?,?,?,?)
                    """, id, span.start(), span.end(), span.parallel(), stopwatch);
        }
    }

    void creditShare(long id, long seconds, List<Interval> intervals) {
        add(id, seconds, null);
        storeIntervals(id, intervals);
    }

    void storeIntervals(long id, List<Interval> intervals) {
        if (intervals.isEmpty()) return;
        db.batchUpdate("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at,parallel) VALUES (?,?,?,?)",
                intervals.stream().map(part -> new Object[]{id, part.start(), part.end(), part.parallel()}).toList());
    }

    private void add(long id, long seconds, String stopwatch) {
        int count = stopwatch == null ? 1 : db.update("""
                INSERT INTO entry_stopwatch_credits(run_id,entry_id) VALUES (?,?) ON CONFLICT DO NOTHING
                """, stopwatch, id);
        int updated = db.update("""
                UPDATE entries SET duration_seconds=coalesce(duration_seconds,0)+?, duration_count=duration_count+?
                WHERE id=? AND coalesce(duration_seconds,0)<=? AND duration_count<=?
                """, seconds, count, id, Long.MAX_VALUE - seconds, Long.MAX_VALUE - count);
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Entry time or count would exceed its maximum");
    }

}
