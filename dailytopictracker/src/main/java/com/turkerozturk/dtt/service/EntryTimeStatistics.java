package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.DurationDisplay;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigInteger;
import java.time.LocalDate;
import java.time.Instant;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class EntryTimeStatistics {
    private final NamedParameterJdbcTemplate jdbc;
    private final AppTimeZoneProvider clock;
    private final TopicTagService topicTags;

    public record Totals(BigInteger seconds, BigInteger additions) {
        private static final Totals ZERO = new Totals(BigInteger.ZERO, BigInteger.ZERO);

        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }

        Totals plus(Totals other) {
            return new Totals(seconds.add(other.seconds), additions.add(other.additions));
        }
    }

    public record StatusCounts(long done, long warning, long notMarked) {
        private StatusCounts with(Integer status) {
            if (status == null) return this;
            return switch (status) {
                case 1 -> new StatusCounts(done + 1, warning, notMarked);
                case 2 -> new StatusCounts(done, warning + 1, notMarked);
                default -> new StatusCounts(done, warning, notMarked + 1);
            };
        }
    }

    public record TopicTime(long id, String topic, String category, Totals totals, StatusCounts statuses) {}
    public record UnmatchedTopic(TopicTime topic, List<String> tags) {}
    public record TagMember(TopicTime topic, BigInteger seconds) {
        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }
    }
    public record Report(List<TopicTime> topics, Totals totals) {}

    public record TagTime(String name, BigInteger seconds, List<TagMember> members, Map<LocalDate,BigInteger> daily) {
        // Only dates and decimal seconds go into the chart's sparse HTML attribute.
        public String series() {
            return daily.entrySet().stream().map(e -> e.getKey() + ":" + e.getValue()).collect(Collectors.joining(","));
        }

        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }
    }

    public record TagReport(List<String> options, List<String> selected, List<TagTime> rows, BigInteger seconds,
                            List<UnmatchedTopic> unmatched) {
        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }
    }

    @Transactional(readOnly = true)
    public TagReport byTag(LocalDate start, LocalDate end, List<String> selection, boolean explicit) {
        var byDay = new HashMap<Long,TreeMap<LocalDate,BigInteger>>();
        var daily = new HashMap<String,Map<LocalDate,BigInteger>>();
        var topics = aggregate(start, end, List.of(), false, byDay);
        var tagsByTopic = topicTags.tagsForTopics(topics.keySet());
        var options = tagsByTopic.values().stream().flatMap(List::stream).distinct().sorted().toList();
        var selected = explicit ? selection : options;
        var chosen = new HashSet<>(selected);
        var totals = new LinkedHashMap<String, BigInteger>();
        var members = new HashMap<String, List<TagMember>>();
        var unmatched = new ArrayList<UnmatchedTopic>();
        selected.forEach(tag -> totals.put(tag, BigInteger.ZERO));

        topics.forEach((id, topic) -> {
            var allTags = tagsByTopic.getOrDefault(id, List.of());
            var matching = allTags.stream().filter(chosen::contains).sorted().toList();
            if (matching.isEmpty()) {
                unmatched.add(new UnmatchedTopic(topic, allTags));
                return;
            }
            // Carry whole-second remainders across days, so each line sums to its original pie slice.
            var shares = new BigInteger[matching.size()];
            java.util.Arrays.fill(shares, BigInteger.ZERO);
            var divisor = BigInteger.valueOf(matching.size());
            int offset = 0;
            for (var day : byDay.get(id).entrySet()) {
                var part = day.getValue().divideAndRemainder(divisor);
                int extra = part[1].intValueExact();
                for (int i=0; i<shares.length; i++) {
                    var seconds = i < extra ? part[0].add(BigInteger.ONE) : part[0];
                    if (seconds.signum() == 0) continue;
                    int slot = (i + offset) % shares.length;
                    shares[slot] = shares[slot].add(seconds);
                    daily.computeIfAbsent(matching.get(slot), ignored -> new TreeMap<>())
                            .merge(day.getKey(), seconds, BigInteger::add);
                }
                offset = (offset + extra) % shares.length;
            }
            for (int index = 0; index < matching.size(); index++) {
                var seconds = shares[index];
                String tag = matching.get(index);
                totals.merge(tag, seconds, BigInteger::add);
                members.computeIfAbsent(tag, ignored -> new ArrayList<>()).add(new TagMember(topic, seconds));
            }
        });

        var rows = totals.entrySet().stream().map(entry -> new TagTime(entry.getKey(), entry.getValue(),
                        members.getOrDefault(entry.getKey(), List.of()).stream()
                                .sorted(Comparator.comparing(TagMember::seconds).reversed()
                                        .thenComparing(member -> member.topic().id())).toList(),
                        daily.getOrDefault(entry.getKey(), Map.of())))
                .sorted(Comparator.comparing(TagTime::seconds).reversed().thenComparing(TagTime::name)).toList();
        unmatched.sort(Comparator.comparing((UnmatchedTopic item) -> item.topic().totals().seconds()).reversed()
                .thenComparing(item -> item.topic().id()));
        return new TagReport(options, selected, rows, totals.values().stream().reduce(BigInteger.ZERO, BigInteger::add), unmatched);
    }

    @Transactional(readOnly = true)
    public Report between(LocalDate start, LocalDate end, List<String> tags, boolean includeAllTopics) {
        var sorted = aggregate(start, end, tags, includeAllTopics, null).values().stream().sorted(Comparator
                .<TopicTime, BigInteger>comparing(topic -> topic.totals().seconds()).reversed()
                .thenComparing(Comparator.<TopicTime, BigInteger>comparing(topic -> topic.totals().additions()).reversed())
                .thenComparing(TopicTime::id)).toList();
        var totals = sorted.stream().map(TopicTime::totals).reduce(Totals.ZERO, Totals::plus);
        return new Report(sorted, totals);
    }

    private Map<Long, TopicTime> aggregate(LocalDate start, LocalDate end, List<String> tags,
                                           boolean includeAllTopics, Map<Long,TreeMap<LocalDate,BigInteger>> byDay) {
        var zone = clock.getZoneId();
        var sql = new StringBuilder("""
                SELECT t.id, t.name, c.name, e.duration_seconds, e.duration_count,
                       CASE WHEN e.id IS NOT NULL THEN COALESCE(e.status, 0) END, e.date_millis_ymd
                FROM topics t JOIN categories c ON c.id = t.category_id
                """);
        sql.append(includeAllTopics ? " LEFT JOIN entries e " : " JOIN entries e ");
        sql.append("""
                ON e.topic_id = t.id AND e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                """);
        if (byDay == null) sql.append(" AND (e.duration_seconds > 0 OR e.duration_count > 0)");
        sql.append(" WHERE 1 = 1 ");
        var params = new MapSqlParameterSource("start", start.atStartOfDay(zone).toInstant().toEpochMilli())
                .addValue("end", end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        TopicTagService.appendTopicFilter(sql, params, tags, List.of());

        var topics = new HashMap<Long, TopicTime>();
        jdbc.query(sql.toString(), params, (RowCallbackHandler) row -> {
            long id = row.getLong(1);
            var added = new Totals(BigInteger.valueOf(row.getLong(4)), BigInteger.valueOf(row.getLong(5)));
            if (byDay != null) {
                var date = Instant.ofEpochMilli(row.getLong(7)).atZone(zone).toLocalDate();
                byDay.computeIfAbsent(id, ignored -> new TreeMap<>()).merge(date, added.seconds(), BigInteger::add);
            }
            var topic = topics.get(id);
            int rawStatus = row.getInt(6);
            Integer status = row.wasNull() ? null : rawStatus;
            topics.put(id, topic == null ? new TopicTime(id, row.getString(2), row.getString(3), added,
                            new StatusCounts(0, 0, 0).with(status))
                    : new TopicTime(id, topic.topic(), topic.category(), topic.totals().plus(added), topic.statuses().with(status)));
        });

        return topics;
    }
}
