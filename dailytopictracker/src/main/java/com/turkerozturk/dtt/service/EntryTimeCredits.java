package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EntryTimeCredits {
    private final JdbcTemplate db;
    private final AppTimeZoneProvider clock;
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
        var anchor = db.queryForObject("SELECT topic_id,date_millis_ymd FROM entries WHERE id=?",
                (rs, i) -> {
                    long timestamp = rs.getLong(2);
                    return new Anchor(rs.getLong(1), rs.getObject(2) == null ? null : day(timestamp));
                }, entryId);
        if (intervals.isEmpty() || !day(startedAt).equals(anchor.date())) {
            add(entryId, seconds, stopwatch);
            return;
        }
        var milliseconds = new LinkedHashMap<LocalDate, Long>();
        for (var interval : intervals) {
            long from = interval.start();
            while (from < interval.end()) {
                var day = day(from);
                long boundary = Math.min(interval.end(), midnight(day.plusDays(1)));
                milliseconds.merge(day, boundary - from, Long::sum);
                from = boundary;
            }
        }
        long accounted = 0;
        long written = 0;
        boolean created = false;
        for (Map.Entry<LocalDate, Long> piece : milliseconds.entrySet()) {
            accounted += piece.getValue();
            long units = accounted / 1000 - written;
            written += units;
            if (units == 0) continue;
            long destination = entryId;
            if (!piece.getKey().equals(anchor.date())) {
                long start = midnight(piece.getKey());
                long end = midnight(piece.getKey().plusDays(1));
                var found = db.queryForList("""
                        SELECT id FROM entries WHERE topic_id=? AND date_millis_ymd>=? AND date_millis_ymd<?
                        ORDER BY date_millis_ymd,id LIMIT 1
                        """, Long.class, anchor.topicId(), start, end);
                if (found.isEmpty()) {
                    destination = db.queryForObject("""
                            INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES (?,?,0) RETURNING id
                            """, Long.class, anchor.topicId(), start);
                    created = true;
                } else destination = found.get(0);
            }
            add(destination, units, stopwatch);
        }
        if (created) topics.updateTopicStatus(anchor.topicId());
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

    private LocalDate day(long millis) {
        return Instant.ofEpochMilli(millis).atZone(clock.getZoneId()).toLocalDate();
    }

    private long midnight(LocalDate day) {
        return day.atStartOfDay(clock.getZoneId()).toInstant().toEpochMilli();
    }
}
