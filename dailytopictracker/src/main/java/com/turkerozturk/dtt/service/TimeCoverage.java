package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;

@Service
@RequiredArgsConstructor
public class TimeCoverage {
    private final JdbcTemplate db;

    record Span(Long entryId, String topic, long start, long end) {}

    public record Row(Long entryId, String topic, String start, String end, long seconds, long startMs, long endMs) {}
    public record Block(boolean recorded, double percent, String label, long startMs, long endMs) {}
    public record Day(List<Row> rows, List<Block> blocks, long recordedSeconds, long unrecordedSeconds) {}

    /** Only known intervals belonging to the selected entries. Unknown coverage is distinct from zero. */
    public OptionalLong recordedSeconds(List<Long> entryIds) {
        if (entryIds.isEmpty()) return OptionalLong.empty();
        return new NamedParameterJdbcTemplate(db).query("""
                SELECT started_at, ended_at FROM entry_time_intervals
                WHERE entry_id IN (:ids) ORDER BY started_at, ended_at
                """, Map.of("ids", entryIds), rows -> {
            long through = Long.MIN_VALUE;
            long millis = 0;
            while (rows.next()) {
                long start = Math.max(through, rows.getLong(1));
                long end = rows.getLong(2);
                if (end > start) millis += end - start;
                through = Math.max(through, end);
            }
            return millis == 0 ? OptionalLong.empty() : OptionalLong.of(millis / 1000);
        });
    }

    public long availableThrough() {
        Long pending = db.queryForObject("SELECT MIN(credited_at) FROM entry_stopwatches WHERE keep_idle=0", Long.class);
        long now = System.currentTimeMillis();
        return pending == null ? now : Math.min(now, pending);
    }

    public Day report(LocalDate date, DayBoundary boundary) {
        long start = boundary.start(date);
        long end = boundary.start(date.plusDays(1));
        if (end <= start) return new Day(List.of(), List.of(), 0, 0);
        var raw = db.query("""
                SELECT i.entry_id, t.name, i.started_at, i.ended_at
                FROM entry_time_intervals i
                JOIN entries e ON e.id = i.entry_id
                JOIN topics t ON t.id = e.topic_id
                WHERE i.ended_at > ? AND i.started_at < ?
                ORDER BY i.entry_id, i.started_at, i.ended_at
                """, (rs, row) -> new Span(rs.getLong(1), rs.getString(2),
                Math.max(start, rs.getLong(3)), Math.min(end, rs.getLong(4))), start, end);

        var dateTime = DateTimeFormatter.ofPattern(end - start == 86_400_000L ? "HH:mm:ss" : "HH:mm:ss XXX")
                .withZone(boundary.zone());
        return summarize(raw, start, end, dateTime);
    }

    static Day summarize(List<Span> raw, long start, long end, DateTimeFormatter time) {
        // Each saved interval is independently selectable. Merge only for the coverage bar below.
        var activity = new ArrayList<>(raw);
        activity.sort(Comparator.comparingLong(Span::start).thenComparing(Span::entryId));
        var table = new ArrayList<>(activity);
        var blocks = new ArrayList<Block>();
        long covered = 0;
        long cursor = start;
        long busyStart = start;
        for (Span entry : activity) {
            if (entry.start() > cursor) {
                if (cursor > busyStart) {
                    blocks.add(block(true, busyStart, cursor, end - start, time));
                    covered += cursor - busyStart;
                }
                addGap(cursor, entry.start(), end - start, time, table, blocks);
                busyStart = entry.start();
            }
            cursor = Math.max(cursor, entry.end());
        }
        if (cursor > busyStart) {
            blocks.add(block(true, busyStart, cursor, end - start, time));
            covered += cursor - busyStart;
        }
        if (cursor < end) addGap(cursor, end, end - start, time, table, blocks);
        table.sort(Comparator.comparingLong(Span::start));
        return new Day(table.stream().map(span -> new Row(span.entryId(), span.topic(), label(span.start(), time),
                label(span.end(), time), (span.end() - span.start()) / 1000, span.start(), span.end())).toList(),
                List.copyOf(blocks), covered / 1000, (end - start - covered) / 1000);
    }

    private static void addGap(long start, long end, long total, DateTimeFormatter time,
                               List<Span> table, List<Block> blocks) {
        table.add(new Span(null, null, start, end));
        blocks.add(block(false, start, end, total, time));
    }

    private static Block block(boolean recorded, long start, long end, long total, DateTimeFormatter time) {
        return new Block(recorded, (end - start) * 100.0 / total, label(start, time) + " – " + label(end, time), start, end);
    }

    private static String label(long timestamp, DateTimeFormatter time) {
        return time.format(Instant.ofEpochMilli(timestamp));
    }
}
