package com.turkerozturk.dtt.goals;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.goals.DailyGoal.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class GoalPeriods {
    private final DailyGoals goals;
    private final JdbcTemplate db;
    private final AppTimeZoneProvider clock;

    public record Metric(Measure value, String perDay, String due, String pace) {
        public String percentage() {
            if (value.target().signum() == 0) return "";
            return value.actual().multiply(BigInteger.valueOf(100)).divide(value.target()).toString();
        }
        public boolean above() { return value.actual().compareTo(value.target()) > 0; }
        public boolean met() { return value.actual().compareTo(value.target()) >= 0; }
        public String difference() { return value.display(value.target().subtract(value.actual()).abs()); }
        public boolean distribution() { return pace != null && pace.contains("×"); }

        // Time rounds up to a second. For integer counts distribute the remainder over
        // just the necessary days, e.g. 5 checks in 3 days means 2 + 2 + 1.
        static String pace(Measure m, long days) {
            if (days == 0 || m.actual().compareTo(m.target()) >= 0) return null;
            var qr = m.target().subtract(m.actual()).divideAndRemainder(BigInteger.valueOf(days));
            if (qr[1].signum() == 0) return m.display(qr[0]);
            var high = qr[0].add(BigInteger.ONE);
            if (m.duration()) return m.display(high);
            return qr[1] + " × " + high + " + " + (days - qr[1].longValueExact()) + " × " + qr[0];
        }
    }

    public record Detail(LocalDate day, List<Measure> measures, State state) {}
    public record Card(DailyGoal goal, String scope, GoalWindow window, State state, long left, long elapsed,
                       long logged, long reached, long over, List<Metric> metrics, List<Detail> details) {
        public String scopeKey() { return "gp." + goal.scope().name().toLowerCase(Locale.ROOT); }
        public boolean earned() { return state == State.MET || state == State.KEPT; }
        public GoalWindow next() { return window.shift(1, window.equals(GoalWindow.month(window.from()))); }
    }
    public record Report(List<Card> cards, List<DailyGoal> inactive) {
        public long earned() { return cards.stream().filter(Card::earned).count(); }
        public long over() { return cards.stream().filter(c -> c.state() == State.OVER).count(); }
    }

    private static class Bucket {
        final DailyGoal goal;
        final GoalWindow range;
        final Totals sum = new Totals();
        final NavigableMap<LocalDate, Totals> dates = new TreeMap<>();

        Bucket(DailyGoal goal, GoalWindow range) {
            this.goal = goal;
            this.range = range;
        }

        void add(LocalDate date, boolean done, long seconds, long count) {
            if (date.isBefore(range.from()) || date.isAfter(range.through())) return;
            sum.add(done, seconds, count);
            dates.computeIfAbsent(date, k -> new Totals()).add(done, seconds, count);
        }

        Card card(LocalDate today, boolean period, DailyGoals.Selection selection, NavigableSet<LocalDate> recorded) {
            long left = range.left(today), elapsed = range.elapsed(today);
            long logged = recorded.subSet(range.from(), true, range.through(), true).size();
            var measures = goal.measures(sum, period ? 1 : range.days());
            State state = !selection.members().containsKey(goal.id()) ? State.MISSING
                    : elapsed == 0 ? State.FUTURE : goal.result(measures, left == 0, logged > 0);
            var daily = goal.measures(sum, 1);
            var due = goal.measures(sum, elapsed);
            var metrics = new ArrayList<Metric>();
            for (int i = 0; i < measures.size(); i++) {
                var m = measures.get(i);
                boolean needsPace = !goal.limited() && state != State.MET && state != State.MISSING;
                metrics.add(new Metric(m, period ? null : m.display(daily.get(i).target()),
                        !period && elapsed > 0 && elapsed < range.days() ? m.display(due.get(i).target()) : null,
                        needsPace ? Metric.pace(m, left) : null));
            }
            var details = new ArrayList<Detail>();
            long reached = 0, over = 0;
            // Other topics alone can establish a logged day for a daily upper limit.
            if (!period && goal.limited() && state != State.MISSING)
                reached = logged - (left > 0 && elapsed > 0 && recorded.contains(today) ? 1 : 0);
            for (var entry : dates.descendingMap().entrySet()) {
                var day = entry.getKey();
                var values = goal.measures(entry.getValue(), 1);
                State status = period ? null : goal.result(values, day.isBefore(today), true);
                if (status == State.MET) reached++;
                if (status == State.OVER) {
                    over++;
                    if (day.isBefore(today)) reached--;
                }
                details.add(new Detail(day, values, status));
            }
            String scope = goal.scope() == Scope.TAGS ? String.join(" / ", goal.tags()) : selection.labels().get(goal.id());
            return new Card(goal, scope, range, state, left, elapsed, logged,
                    reached, over, metrics, details);
        }
    }

    @Transactional(readOnly = true)
    public Report report(GoalWindow filter, LocalDate today, boolean period) {
        var selection = goals.select(filter.from(), filter.through(), period);
        var buckets = new ArrayList<Bucket>();
        Map<Long,List<Bucket>> byTopic = new HashMap<>();
        for (var goal : selection.active()) {
            var bucket = new Bucket(goal, GoalWindow.active(goal, filter, period));
            buckets.add(bucket);
            for (long id : selection.members().getOrDefault(goal.id(), List.of()))
                byTopic.computeIfAbsent(id, k -> new ArrayList<>()).add(bucket);
        }
        if (buckets.isEmpty()) return new Report(List.of(), selection.inactive());
        var start = buckets.stream().map(b -> b.range.from()).min(LocalDate::compareTo).orElseThrow();
        var last = buckets.stream().map(b -> b.range.through()).max(LocalDate::compareTo).orElseThrow();
        var end = last.isAfter(today) ? today : last;
        var logged = new TreeSet<LocalDate>();
        var zone = clock.getZoneId();
        // One pass for the entire window. The existing membership UNION deduplicates multi-tag matches.
        if (!start.isAfter(end)) db.query("""
                SELECT topic_id,date_millis_ymd,status,duration_seconds,duration_count
                FROM entries WHERE date_millis_ymd >= ? AND date_millis_ymd < ?
                """, (RowCallbackHandler) r -> {
            var date = Instant.ofEpochMilli(r.getLong(2)).atZone(zone).toLocalDate();
            logged.add(date);
            for (var bucket : byTopic.getOrDefault(r.getLong(1), List.of()))
                bucket.add(date, r.getInt(3) == 1, r.getLong(4), r.getLong(5));
        }, start.atStartOfDay(zone).toInstant().toEpochMilli(), end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        if (period) buckets.sort(Comparator.comparing(b -> b.range.through()));
        return new Report(buckets.stream().map(b -> b.card(today, period, selection, logged)).toList(),
                selection.inactive().stream().sorted(Comparator.comparing(DailyGoal::starts,
                        Comparator.nullsLast(Comparator.reverseOrder()))).toList());
    }
}
