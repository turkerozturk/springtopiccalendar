package com.turkerozturk.dtt.reports;

import com.turkerozturk.dtt.helper.DurationDisplay;
import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import com.turkerozturk.dtt.service.TimeCoverage;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Entry totals and clock coverage answer different questions. Never subtract one from the other. */
@Service
@RequiredArgsConstructor
public class WeeklyReview {
    private final JdbcTemplate db;
    private final TimeCoverage coverage;

    public record Topic(long id, String name, String category) {}
    public record Amount(BigInteger seconds, int done) {
        static final Amount ZERO = new Amount(BigInteger.ZERO, 0);
        public String time() { return DurationDisplay.formatTotal(seconds); }
        Amount plus(Amount value) { return new Amount(seconds.add(value.seconds), done + value.done); }
    }
    public record Change(Topic topic, Amount before, Amount current) {
        public BigInteger delta() { return current.seconds.subtract(before.seconds); }
        public String difference() {
            int sign = delta().signum();
            return sign == 0 ? "—" : (sign < 0 ? "−" : "+") + DurationDisplay.formatTotal(delta().abs());
        }
        public int share(Amount total) {
            return total.seconds.signum() == 0 ? 0 :
                    current.seconds.multiply(BigInteger.valueOf(100)).divide(total.seconds).intValue();
        }
    }
    public record Attention(Topic topic, LocalDate date, int days) {}
    public record Day(LocalDate date, long known, long gap, int percent) {}
    public record Report(LocalDate start, LocalDate end, boolean partial, Change total, Change rest,
                         List<Change> changes, Change drop, Change rise, List<Day> days, long gaps,
                         List<Attention> unstarted, List<Attention> repeated, List<Attention> dormant) {}

    @Transactional(readOnly = true)
    public Report build(LocalDate week, DayBoundary boundary, long now, String restTag) {
        var today = boundary.date(now);
        var start = week.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        var end = start.plusDays(6).isAfter(today) ? today : start.plusDays(6);
        var zone = boundary.zone();
        var after = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var lookback = end.minusDays(27);
        var catalog = new LinkedHashMap<Long, Topic>();
        var eligible = new HashSet<Long>();
        var last = new HashMap<Long, LocalDate>();
        var rest = new HashSet<Long>();
        db.query("""
                SELECT t.id, t.name, c.name, a.latest, c.is_archived, t.move_purpose, t.end_date_millis_ymd,
                    EXISTS(SELECT 1 FROM topic_tags tag WHERE tag.topic_id=t.id AND tag.tag=?) AS rest
                FROM topics t JOIN categories c ON t.category_id=c.id
                LEFT JOIN (SELECT topic_id, max(date_millis_ymd) AS latest FROM entries
                    WHERE date_millis_ymd < ? AND (status=1 OR duration_seconds>0) GROUP BY topic_id) a ON a.topic_id=t.id
                ORDER BY t.name COLLATE NOCASE, t.id
                """, (RowCallbackHandler) row -> {
            long id = row.getLong(1);
            catalog.put(id, new Topic(id, row.getString(2), row.getString(3)));
            if (row.getObject(4) != null) last.put(id, boundary.calendarDate(row.getLong(4)));
            if (row.getBoolean("rest")) rest.add(id);
            if (!row.getBoolean(5) && !Set.of("AVOID", "EVENT").contains(row.getString(6))
                    && (row.getObject(7) == null || !boundary.calendarDate(row.getLong(7)).isBefore(end))) eligible.add(id);
        }, restTag, after);

        var current = new HashMap<Long, Amount>();
        var before = new HashMap<Long, Amount>();
        var pending = new HashMap<Long, TreeSet<LocalDate>>();
        db.query("""
                SELECT topic_id,date_millis_ymd,status,duration_seconds FROM entries
                WHERE date_millis_ymd >= ? AND date_millis_ymd < ?
                """, (RowCallbackHandler) row -> {
            long id = row.getLong(1);
            LocalDate date = boundary.calendarDate(row.getLong(2));
            var amount = new Amount(BigInteger.valueOf(row.getLong(4)), row.getInt(3) == 1 ? 1 : 0);
            if (amount.done == 0 && amount.seconds.signum() == 0) {
                pending.computeIfAbsent(id, k -> new TreeSet<>()).add(date);
            } else if (!date.isBefore(start)) {
                current.merge(id, amount, Amount::plus);
            } else if (!date.isBefore(start.minusWeeks(1)) && !date.isAfter(end.minusWeeks(1))) {
                before.merge(id, amount, Amount::plus);
            }
        }, lookback.atStartOfDay(zone).toInstant().toEpochMilli(), after);

        var open = new ArrayList<Attention>();
        for (long id : eligible) {
            if (!current.containsKey(id) && pending.containsKey(id)) {
                var dates = pending.get(id).tailSet(start);
                if (!dates.isEmpty()) open.add(new Attention(catalog.get(id), dates.first(), dates.size()));
            }
        }
        db.query("SELECT topic_id,day FROM game_turns WHERE state='SKIPPED' AND day BETWEEN ? AND ?",
                (RowCallbackHandler) row -> pending.computeIfAbsent(row.getLong(1), k -> new TreeSet<>())
                        .add(LocalDate.parse(row.getString(2))), lookback.toString(), end.toString());

        var repeated = new ArrayList<Attention>();
        var dormant = new ArrayList<Attention>();
        var changes = new ArrayList<Change>();
        for (var topic : catalog.values()) {
            long id = topic.id;
            if (current.containsKey(id) || before.containsKey(id)) {
                changes.add(new Change(topic, before.getOrDefault(id, Amount.ZERO), current.getOrDefault(id, Amount.ZERO)));
            }
            if (!eligible.contains(id)) continue;
            var latest = last.get(id);
            if (latest != null && !latest.isAfter(end.minusYears(1))) dormant.add(new Attention(topic, latest, 0));
            if (pending.containsKey(id)) {
                var dates = pending.get(id).tailSet(latest == null ? lookback : latest.plusDays(1));
                if (dates.size() >= 3) repeated.add(new Attention(topic, dates.last(), dates.size()));
            }
        }
        open.sort(Comparator.comparing(Attention::date).thenComparing(a -> a.topic.id));
        repeated.sort(Comparator.comparingInt(Attention::days).reversed());
        dormant.sort(Comparator.comparing(Attention::date));
        changes.sort(Comparator.comparing((Change x) -> x.current.seconds).reversed()
                .thenComparing(x -> x.before.seconds, Comparator.reverseOrder()));
        var drop = changes.stream().filter(x -> x.delta().signum() < 0).min(Comparator.comparing(Change::delta));
        var rise = changes.stream().filter(x -> x.delta().signum() > 0).max(Comparator.comparing(Change::delta));

        var days = new ArrayList<Day>();
        for (var date = start; !date.isAfter(end); date = date.plusDays(1)) {
            long stop = Math.min(now, boundary.start(date.plusDays(1)));
            long elapsed = Math.max(0, stop - boundary.start(date));
            long known = coverage.report(date, boundary).blocks().stream().filter(TimeCoverage.Block::recorded)
                    .mapToLong(b -> Math.max(0, Math.min(stop, b.endMs()) - b.startMs())).sum();
            days.add(new Day(date, known / 1000, (elapsed - known) / 1000, elapsed == 0 ? 0 : (int)(100 * known / elapsed)));
        }
        return new Report(start, end, end.equals(today), sum(changes), sum(changes.stream()
                .filter(x -> rest.contains(x.topic.id)).toList()), changes, drop.orElse(null), rise.orElse(null),
                days, days.stream().mapToLong(Day::gap).sum(), open, repeated, dormant);
    }

    private static Change sum(List<Change> values) {
        return new Change(null, values.stream().map(Change::before).reduce(Amount.ZERO, Amount::plus),
                values.stream().map(Change::current).reduce(Amount.ZERO, Amount::plus));
    }
}
