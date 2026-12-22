package com.turkerozturk.dtt.reports;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

@Service
@RequiredArgsConstructor
public class HistoryPatterns {
    private final JdbcTemplate db;

    public record Topic(long id, String label) {}
    public enum Mode {
        ACTIVITY("Done or time logged"), DONE("Done"), MINUTES("At least this many minutes"),
        EVENING("Recorded between 21:00 and midnight");
        private final String label;
        Mode(String label) { this.label = label; }
        public String label() { return label; }
    }

    public record Rule(long topic, Mode mode, int minutes) {}
    public record Pair(LocalDate anchor, LocalDate outcome, boolean matchA, boolean matchB) {}
    public record Rates(int withA, int both, int withoutA, int onlyB) {
        public int size() { return withA + withoutA; }
        public boolean small() { return withA < 5 || withoutA < 5; }
        public String difference() {
            if (withA == 0 || withoutA == 0) return "—";
            double points = 100.0 * both / withA - 100.0 * onlyB / withoutA;
            return String.format(Locale.ROOT, "%+.1f pp", points);
        }
        public String withRate() { return rate(both, withA); }
        public String withoutRate() { return rate(onlyB, withoutA); }
        private static String rate(int count, int n) {
            return n == 0 ? "—" : String.format(Locale.ROOT, "%.1f%%", 100.0 * count / n);
        }
    }
    public record Comparison(int lag, Rates rates, long excluded) {}
    public record Month(YearMonth month, Rates rates) {}
    public record Report(List<Comparison> comparisons, List<Month> monthly, List<Pair> samples, int page, int pages) {}

    private static class Count {
        int withA, both, withoutA, onlyB;
        void add(Pair pair) {
            if (pair.matchA) {
                withA++;
                if (pair.matchB) both++;
            } else {
                withoutA++;
                if (pair.matchB) onlyB++;
            }
        }
        Rates rates() { return new Rates(withA, both, withoutA, onlyB); }
    }
    private static class Record {
        boolean done, evening;
        BigInteger seconds = BigInteger.ZERO;

        boolean matches(Rule rule) {
            return switch (rule.mode) {
                case DONE -> done;
                case ACTIVITY -> done || seconds.signum() > 0;
                case MINUTES -> seconds.compareTo(BigInteger.valueOf(60L * rule.minutes)) >= 0;
                case EVENING -> evening;
            };
        }
    }
    private static class Day {
        final Record a = new Record();
        final Record b = new Record();
    }

    public List<Topic> topics() {
        return db.query("""
                SELECT t.id, t.name, c.name FROM topics t JOIN categories c ON c.id=t.category_id
                ORDER BY t.name COLLATE NOCASE, c.name, t.id
                """, (r, i) -> new Topic(r.getLong(1), r.getString(2) + " · " + r.getString(3) + " · #" + r.getLong(1)));
    }

    @Transactional(readOnly = true)
    public Report compare(Rule a, Rule b, LocalDate from, LocalDate through, int detailLag, int page, ZoneId zone) {
        long start = from.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = through.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var days = new TreeMap<LocalDate, Day>();
        // A day with only planned or warning entries is not an observed day.
        db.query("""
                SELECT topic_id,date_millis_ymd,status,duration_seconds FROM entries
                WHERE date_millis_ymd>=? AND date_millis_ymd<? AND (status=1 OR duration_seconds>0)
                """, (RowCallbackHandler) row -> {
            var date = Instant.ofEpochMilli(row.getLong(2)).atZone(zone).toLocalDate();
            var day = days.computeIfAbsent(date, key -> new Day());
            long topic = row.getLong(1);
            var record = topic == a.topic ? day.a : topic == b.topic ? day.b : null;
            if (record == null) return;
            record.done |= row.getInt(3) == 1;
            record.seconds = record.seconds.add(BigInteger.valueOf(row.getLong(4)));
        }, start, end);

        if (a.mode == Mode.EVENING || b.mode == Mode.EVENING) {
            // Unknown placement of a manual duration cannot be used as evidence of a late session.
            db.query("""
                    SELECT e.topic_id, i.started_at, i.ended_at FROM entry_time_intervals i
                    JOIN entries e ON i.entry_id=e.id WHERE e.topic_id IN (?,?) AND i.ended_at>? AND i.started_at<?
                    """, (RowCallbackHandler) row -> {
                boolean first = row.getLong(1) == a.topic;
                if ((first ? a : b).mode != Mode.EVENING) return;
                long low = Math.max(start, row.getLong(2)), high = Math.min(end, row.getLong(3));
                var date = Instant.ofEpochMilli(low).atZone(zone).toLocalDate();
                var last = Instant.ofEpochMilli(high - 1).atZone(zone).toLocalDate();
                for (; !date.isAfter(last); date = date.plusDays(1)) {
                    if (date.atTime(21, 0).atZone(zone).toInstant().toEpochMilli() >= high) continue;
                    var day = days.get(date);
                    if (day != null) (first ? day.a : day.b).evening = true;
                }
            }, a.topic, b.topic, start, end);
        }
        return summarize(days, a, b, from, through, detailLag, page);
    }

    private static Report summarize(Map<LocalDate, Day> days, Rule a, Rule b, LocalDate from, LocalDate through,
                                    int detailLag, int page) {
        var comparisons = new ArrayList<Comparison>();
        var monthly = new TreeMap<YearMonth, Count>(Comparator.reverseOrder());
        var pairs = new ArrayList<Pair>();
        for (int lag : List.of(0, 1, 3)) {
            var count = new Count();
            for (var item : days.entrySet()) {
                var date = item.getKey();
                var otherDate = date.plusDays(lag);
                var other = days.get(otherDate);
                if (other == null) continue;
                var pair = new Pair(date, otherDate, item.getValue().a.matches(a), other.b.matches(b));
                count.add(pair);
                if (lag == detailLag) {
                    monthly.computeIfAbsent(YearMonth.from(date), key -> new Count()).add(pair);
                    pairs.add(pair);
                }
            }
            var rates = count.rates();
            long possible = Math.max(0, ChronoUnit.DAYS.between(from, through) + 1 - lag);
            comparisons.add(new Comparison(lag, rates, possible - rates.size()));
        }
        var months = monthly.entrySet().stream().map(e -> new Month(e.getKey(), e.getValue().rates())).toList();
        final int size = 25;
        int pages = Math.max(1, (pairs.size() + size - 1) / size);
        page = Math.min(pages, Math.max(1, page));
        java.util.Collections.reverse(pairs);
        return new Report(comparisons, months, pairs.subList((page - 1) * size, Math.min(page * size, pairs.size())), page, pages);
    }
}
