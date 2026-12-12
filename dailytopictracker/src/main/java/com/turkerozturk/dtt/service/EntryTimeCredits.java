package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EntryTimeCredits {
    private final JdbcTemplate db;
    private final TimerDaySettings days;
    private final TopicService topics;

    public record Interval(long start, long end) {}
    public record Totals(Long durationSeconds, long durationCount) {}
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
                add(entryId, piece.getValue(), stopwatch);
            } else {
                created |= creditDay(anchor.topicId(), date, piece.getValue(), stopwatch, period);
            }
        }
        if (created) topics.updateTopicStatus(anchor.topicId());
    }

    public Map<LocalDate, Long> idleParts(IdleClock.Claim claim, DayBoundary boundary) {
        return allocate(List.of(new Interval(claim.since(), claim.through())), boundary);
    }

    public void creditIdle(long entryId, long topicId, IdleClock.Claim claim, long seconds) {
        var period = days.current();
        if (!period.crosses(claim.since(), claim.through())) {
            add(entryId, seconds, null);
            return;
        }
        creditDays(topicId, idleParts(claim, period), period);
    }

    public void creditDays(long topicId, Map<LocalDate, Long> parts, DayBoundary period) {
        boolean created = false;
        for (var piece : parts.entrySet()) {
            created |= creditDay(topicId, piece.getKey(), piece.getValue(), null, period);
        }
        if (created) topics.updateTopicStatus(topicId);
    }

    private boolean creditDay(long topicId, LocalDate date, long seconds, String stopwatch, DayBoundary period) {
        long start = date.atStartOfDay(period.zone()).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(period.zone()).toInstant().toEpochMilli();
        var found = db.queryForList("""
                SELECT id FROM entries WHERE topic_id=? AND date_millis_ymd>=? AND date_millis_ymd<?
                ORDER BY date_millis_ymd,id LIMIT 1
                """, Long.class, topicId, start, end);
        long id = found.isEmpty() ? db.queryForObject("""
                INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES (?,?,0) RETURNING id
                """, Long.class, topicId, start) : found.get(0);
        add(id, seconds, stopwatch);
        return found.isEmpty();
    }

    private static Map<LocalDate, Long> allocate(List<Interval> intervals, DayBoundary period) {
        var parts = new LinkedHashMap<LocalDate, Long>();
        long elapsed = 0;
        for (var interval : intervals) {
            long from = interval.start();
            while (from < interval.end()) {
                var day = period.date(from);
                long until = Math.min(interval.end(), period.start(day.plusDays(1)));
                long previous = elapsed / 1000;
                elapsed += until - from;
                long seconds = elapsed / 1000 - previous;
                if (seconds > 0) parts.merge(day, seconds, Long::sum);
                from = until;
            }
        }
        return parts;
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
