package com.turkerozturk.dtt.schedule;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Locale;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

@Service
@RequiredArgsConstructor
public class TopicScheduleService {
    public static final int MAX_NAME_LENGTH = 100;
    private static final int QUERY_BATCH_SIZE = 500;
    private static final RowMapper<Rule> RULE_ROW = (rs, index) -> new Rule(rs.getLong("id"), rs.getLong("topic_id"),
            rs.getString("name"), rs.getString("expression"), rs.getBoolean("enabled"));
    private final NamedParameterJdbcTemplate jdbc;
    private final AppTimeZoneProvider timeZone;

    public record Rule(long id, long topicId, String name, String expression, boolean enabled) {}

    public List<Rule> forTopic(long topic) {
        return jdbc.query("""
                SELECT * FROM crontab WHERE topic_id = :topic ORDER BY enabled DESC, name COLLATE NOCASE, id
                """, Map.of("topic", topic), RULE_ROW);
    }

    public Optional<Rule> find(long topic, long id) {
        return jdbc.query("SELECT * FROM crontab WHERE topic_id = :topic AND id = :id",
                Map.of("topic", topic, "id", id), RULE_ROW).stream().findFirst();
    }

    public record Summary(Rule rule, ZonedDateTime next) {}

    public List<Summary> summaries(long topic) {
        var now = ZonedDateTime.now(timeZone.getZoneId());
        return forTopic(topic).stream()
                .map(rule -> new Summary(rule, rule.enabled() ? CronSchedule.parse(rule.expression()).next(now) : null))
                .toList();
    }

    public record CatalogRow(String topicName, String categoryName, Summary schedule) {}

    public List<CatalogRow> catalog(String search) {
        var now = ZonedDateTime.now(timeZone.getZoneId());
        String query = search.toLowerCase(Locale.ROOT);
        Map<String, Optional<ZonedDateTime>> next = new HashMap<>();
        return jdbc.query("""
                SELECT r.*, t.name AS topic_name, c.name AS category_name FROM crontab r
                JOIN topics t ON t.id = r.topic_id JOIN categories c ON c.id = t.category_id
                ORDER BY t.name COLLATE NOCASE, r.id
                """, Map.of(), (rs, i) -> {
                    Rule rule = RULE_ROW.mapRow(rs, i);
                    var occurrence = rule.enabled() ? next.computeIfAbsent(rule.expression(),
                            expression -> Optional.ofNullable(CronSchedule.parse(expression).next(now))).orElse(null) : null;
                    return new CatalogRow(rs.getString("topic_name"), rs.getString("category_name"), new Summary(rule, occurrence));
                }).stream()
                .filter(row -> query.isEmpty() || String.join(" ", row.topicName(), row.categoryName(),
                        row.schedule().rule().name(), row.schedule().rule().expression()).toLowerCase(Locale.ROOT).contains(query))
                .sorted(Comparator.comparing((CatalogRow row) -> !row.schedule().rule().enabled())
                        .thenComparing(row -> row.schedule().next(), Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
    }

    public boolean save(long topic, long id, String name, String expression, boolean enabled) {
        String label = name.strip();
        if (label.isBlank() || label.length() > MAX_NAME_LENGTH || label.lines().count() != 1) {
            throw new IllegalArgumentException("Enter a name up to " + MAX_NAME_LENGTH + " characters on one line.");
        }
        var schedule = CronSchedule.parse(expression);
        var values = Map.of("topic", topic, "id", id, "name", label, "cron", schedule.expression(),
                "enabled", enabled ? 1 : 0);
        if (id == 0) {
            return jdbc.update("""
                    INSERT INTO crontab (topic_id, name, expression, enabled)
                    SELECT id, :name, :cron, :enabled FROM topics WHERE id = :topic
                    """, values) == 1;
        }
        return jdbc.update("""
                UPDATE crontab SET name = :name, expression = :cron, enabled = :enabled
                WHERE topic_id = :topic AND id = :id
                """, values) == 1;
    }

    public boolean delete(long topic, long id) {
        return jdbc.update("DELETE FROM crontab WHERE topic_id = :topic AND id = :id",
                Map.of("topic", topic, "id", id)) == 1;
    }

    public List<ZonedDateTime> nextOccurrences(String expression, int count) {
        var cron = CronSchedule.parse(expression);
        var after = ZonedDateTime.now(timeZone.getZoneId());
        var result = new ArrayList<ZonedDateTime>();
        for (int i = 0; i < count; i++) {
            after = cron.next(after);
            if (after == null) break;
            result.add(after);
        }
        return result;
    }

    public Map<Long, LocalDate> nextDays(Collection<Long> topicIds, LocalDate from) {
        return nextDays(topicIds, from.atStartOfDay(timeZone.getZoneId()).minusNanos(1));
    }

    public Map<Long, LocalDate> nextDays(Collection<Long> topicIds, ZonedDateTime after) {
        var result = new HashMap<Long, LocalDate>();
        var cache = new HashMap<String, Optional<LocalDate>>();
        Consumer<Rule> collect = rule -> cache.computeIfAbsent(rule.expression(), expression ->
                Optional.ofNullable(CronSchedule.parse(expression).next(after))
                        .map(ZonedDateTime::toLocalDate).filter(day -> day.getYear() <= 9999))
                .ifPresent(day -> result.merge(rule.topicId(), day, (first, second) -> first.isBefore(second) ? first : second));
        if (topicIds == null) {
            jdbc.query("SELECT * FROM crontab WHERE enabled = 1", Map.of(), RULE_ROW).forEach(collect);
        } else {
            var ids = List.copyOf(topicIds);
            for (int startIndex = 0; startIndex < ids.size(); startIndex += QUERY_BATCH_SIZE) {
                var batch = ids.subList(startIndex, Math.min(ids.size(), startIndex + QUERY_BATCH_SIZE));
                jdbc.query("SELECT * FROM crontab WHERE enabled = 1 AND topic_id IN (:topics)",
                        Map.of("topics", batch), RULE_ROW).forEach(collect);
            }
        }
        return result;
    }

    public Map<Long, Map<LocalDate, String>> matchingDays(Collection<Long> topicIds, List<LocalDate> days) {
        if (topicIds.isEmpty() || days.isEmpty()) return Map.of();
        var ids = List.copyOf(topicIds);
        var zone = timeZone.getZoneId();
        var results = new HashMap<Long, Map<LocalDate, String>>();
        var byExpression = new HashMap<String, List<LocalDate>>();
        for (int start = 0; start < ids.size(); start += QUERY_BATCH_SIZE) {
            var batch = ids.subList(start, Math.min(ids.size(), start + QUERY_BATCH_SIZE));
            var rules = jdbc.query("""
                    SELECT * FROM crontab WHERE enabled = 1 AND topic_id IN (:topics) ORDER BY name COLLATE NOCASE, id
                    """, Map.of("topics", batch), RULE_ROW);
            for (var rule : rules) {
                var matches = byExpression.computeIfAbsent(rule.expression(),
                        expression -> CronSchedule.parse(expression).matchingDays(days, zone));
                if (matches.isEmpty()) continue;
                var topicDays = results.computeIfAbsent(rule.topicId(), id -> new HashMap<>());
                for (var day : matches) topicDays.merge(day, rule.name(), (first, second) -> first + ", " + second);
            }
        }
        return results;
    }
}
