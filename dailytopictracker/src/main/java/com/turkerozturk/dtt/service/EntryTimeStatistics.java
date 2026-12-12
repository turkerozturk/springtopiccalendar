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

    public record TopicTime(long id, String topic, String category, Totals totals) {}
    public record Report(List<TopicTime> topics, Totals totals) {}

    public record TagTime(String name, BigInteger seconds) {
        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }
    }

    public record TagReport(List<String> options, List<String> selected, List<TagTime> rows, BigInteger seconds) {
        public String displayDuration() {
            return DurationDisplay.formatTotal(seconds);
        }
    }

    @Transactional(readOnly = true)
    public TagReport byTag(LocalDate start, LocalDate end, List<String> selection, boolean explicit) {
        var topics = aggregate(start, end, List.of(), false, true);
        var tagsByTopic = topicTags.tagsForTopics(topics.keySet());
        var options = tagsByTopic.values().stream().flatMap(List::stream).distinct().sorted().toList();
        var selected = explicit ? selection : options;
        var chosen = new HashSet<>(selected);
        var totals = new LinkedHashMap<String, BigInteger>();
        selected.forEach(tag -> totals.put(tag, BigInteger.ZERO));

        topics.forEach((id, topic) -> {
            var matching = tagsByTopic.getOrDefault(id, List.of()).stream().filter(chosen::contains).sorted().toList();
            if (matching.isEmpty()) return;
            var split = topic.totals().seconds().divideAndRemainder(BigInteger.valueOf(matching.size()));
            for (int index = 0; index < matching.size(); index++) {
                var seconds = index < split[1].intValueExact() ? split[0].add(BigInteger.ONE) : split[0];
                totals.merge(matching.get(index), seconds, BigInteger::add);
            }
        });

        var rows = totals.entrySet().stream().map(entry -> new TagTime(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(TagTime::seconds).reversed().thenComparing(TagTime::name)).toList();
        return new TagReport(options, selected, rows, totals.values().stream().reduce(BigInteger.ZERO, BigInteger::add));
    }

    @Transactional(readOnly = true)
    public Report between(LocalDate start, LocalDate end, List<String> tags, boolean includeAllTopics) {
        var sorted = aggregate(start, end, tags, includeAllTopics, false).values().stream().sorted(Comparator
                .<TopicTime, BigInteger>comparing(topic -> topic.totals().seconds()).reversed()
                .thenComparing(Comparator.<TopicTime, BigInteger>comparing(topic -> topic.totals().additions()).reversed())
                .thenComparing(TopicTime::id)).toList();
        var totals = sorted.stream().map(TopicTime::totals).reduce(Totals.ZERO, Totals::plus);
        return new Report(sorted, totals);
    }

    private Map<Long, TopicTime> aggregate(LocalDate start, LocalDate end, List<String> tags,
                                           boolean includeAllTopics, boolean includeZeroEntries) {
        var zone = clock.getZoneId();
        var sql = new StringBuilder("""
                SELECT t.id, t.name, c.name, e.duration_seconds, e.duration_count
                FROM topics t JOIN categories c ON c.id = t.category_id
                """);
        sql.append(includeAllTopics ? " LEFT JOIN entries e " : " JOIN entries e ");
        sql.append("""
                ON e.topic_id = t.id AND e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                """);
        if (!includeZeroEntries) sql.append(" AND (e.duration_seconds > 0 OR e.duration_count > 0)");
        sql.append(" WHERE 1 = 1 ");
        var params = new MapSqlParameterSource("start", start.atStartOfDay(zone).toInstant().toEpochMilli())
                .addValue("end", end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        TopicTagService.appendTopicFilter(sql, params, tags, List.of());

        var topics = new HashMap<Long, TopicTime>();
        jdbc.query(sql.toString(), params, (RowCallbackHandler) row -> {
            long id = row.getLong(1);
            var added = new Totals(BigInteger.valueOf(row.getLong(4)), BigInteger.valueOf(row.getLong(5)));
            var topic = topics.get(id);
            topics.put(id, topic == null ? new TopicTime(id, row.getString(2), row.getString(3), added)
                    : new TopicTime(id, topic.topic(), topic.category(), topic.totals().plus(added)));
        });

        return topics;
    }
}
