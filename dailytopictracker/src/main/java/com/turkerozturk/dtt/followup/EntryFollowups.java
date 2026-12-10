package com.turkerozturk.dtt.followup;

import com.fasterxml.jackson.annotation.JsonValue;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.service.EntryEventService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class EntryFollowups {
    public static final int MAX_TARGETS = 50;
    public static final int MAX_DAYS = 3_652_058;
    private static final LocalDate LAST_DATE = LocalDate.of(9999, 12, 31);

    private static final RowMapper<Rule> RULE_ROW = (rs, i) -> {
        int offset = rs.getInt("offset_days");
        Integer days = rs.wasNull() ? null : offset;
        String fixed = rs.getString("fixed_date");
        return new Rule(rs.getLong("id"), rs.getLong("source_topic_id"), rs.getString("source_name"),
                rs.getLong("target_topic_id"), rs.getString("target_name"), days,
                fixed == null ? null : LocalDate.parse(fixed));
    };

    private final JdbcTemplate jdbc;
    private final EntryRepository entries;
    private final TopicRepository topics;
    private final TopicService topicService;
    private final EntryEventService events;
    private final AppTimeZoneProvider clock;

    public record Rule(long id, long sourceTopicId, String sourceName, long topicId, String topicName,
                       Integer days, LocalDate date) {}
    public record Destination(Long topicId, Integer days, LocalDate date) {}
    public record Selection(List<Long> rules, List<Destination> manual, String revision) {}
    public record Source(long id, long topicId, String topicName, LocalDate date) {}
    public record Draft(Source source, List<Rule> rules) {}
    public enum Action {
        CREATE("Create entry"), LINK("Link existing entry"), EXISTING("Already linked"), BLOCKED("Blocked");

        private final String label;

        Action(String label) {
            this.label = label;
        }

        @JsonValue
        public String label() {
            return label;
        }
    }
    public record Row(Long topicId, String topicName, LocalDate date, Long entryId, Action action, String problem) {}
    public record Preview(Source source, List<Row> rows, String revision, boolean ready) {}
    public record Applied(long topicId, String topicName, LocalDate date, long entryId, String action, boolean created) {}
    public record Result(int created, int linked, int alreadyLinked, List<Applied> entries) {}
    private record Cell(long topicId, LocalDate date) {}

    private static final String RULES = """
            SELECT r.*, s.name AS source_name, t.name AS target_name
            FROM topic_followup_rules r JOIN topics s ON s.id = r.source_topic_id
            JOIN topics t ON t.id = r.target_topic_id
            """;

    public List<Rule> rules(long topicId) {
        return jdbc.query(RULES + " WHERE r.source_topic_id = ? ORDER BY r.id", RULE_ROW, topicId);
    }

    public List<Rule> incoming(long topicId) {
        return jdbc.query(RULES + " WHERE r.target_topic_id = ? AND r.source_topic_id <> ? ORDER BY s.name, r.id",
                RULE_ROW, topicId, topicId);
    }

    @Transactional
    public void saveRule(long source, long id, Destination target) {
        check(target);
        if (source == target.topicId() && Integer.valueOf(0).equals(target.days())) {
            throw bad("A zero-day rule needs a different target topic.");
        }
        if (!topics.existsById(target.topicId())) throw bad("The target topic was removed.");
        String fixed = target.date() == null ? null : target.date().toString();
        int changed = id == 0 ? jdbc.update("""
                INSERT INTO topic_followup_rules(source_topic_id,target_topic_id,offset_days,fixed_date)
                SELECT id, ?, ?, ? FROM topics WHERE id = ?
                  AND (SELECT count(*) FROM topic_followup_rules WHERE source_topic_id = ?) < ?
                """, target.topicId(), target.days(), fixed, source, source, MAX_TARGETS)
                : jdbc.update("""
                UPDATE topic_followup_rules SET target_topic_id = ?, offset_days = ?, fixed_date = ?
                WHERE id = ? AND source_topic_id = ?
                """, target.topicId(), target.days(), fixed, id, source);
        if (changed != 1) throw bad(id == 0 ? "No more than " + MAX_TARGETS + " rules can be saved per topic."
                : "This rule was removed. Reload and try again.");
    }

    public void deleteRule(long source, long id) {
        if (jdbc.update("DELETE FROM topic_followup_rules WHERE source_topic_id = ? AND id = ?", source, id) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @Transactional(readOnly = true)
    public Draft draft(long id) {
        var source = source(id);
        return new Draft(source, rules(source.topicId()));
    }

    @Transactional(readOnly = true)
    public Preview preview(long id, Selection selection) {
        var source = source(id);
        if (source.date() == null) throw bad("Give the source entry a date first.");
        var selected = selection.rules() == null ? List.<Long>of() : selection.rules();
        var manual = selection.manual() == null ? List.<Destination>of() : selection.manual();
        if ((long) selected.size() + manual.size() > MAX_TARGETS) throw bad("Choose up to " + MAX_TARGETS + " follow-ups.");
        var rules = new LinkedHashMap<Long, Rule>();
        for (Rule rule : rules(source.topicId())) rules.put(rule.id(), rule);
        var planned = new LinkedHashMap<Cell, Row>();
        var problems = new ArrayList<Row>();
        var signature = new StringBuilder(source.toString());
        for (Long idOfRule : selected) {
            var rule = rules.get(idOfRule);
            if (rule == null) throw conflict("The source topic or its rules changed. Reopen the dialog.");
            signature.append('\n').append(rule);
            plan(source, new Destination(rule.topicId(), rule.days(), rule.date()), planned, problems);
        }
        for (Destination target : manual) {
            signature.append('\n').append(target);
            plan(source, target, planned, problems);
        }
        var rows = new ArrayList<>(planned.values());
        rows.addAll(problems);
        return new Preview(source, rows, revision(signature + "\n" + rows), !rows.isEmpty() && problems.isEmpty());
    }

    private void plan(Source source, Destination target, LinkedHashMap<Cell, Row> planned, List<Row> problems) {
        check(target);
        String name = jdbc.query("SELECT name FROM topics WHERE id = ?",
                (rs, i) -> Objects.toString(rs.getString(1), "Untitled topic"), target.topicId()).stream()
                .findFirst().orElse(null);
        LocalDate day = target.date() == null ? source.date().plusDays(target.days()) : target.date();
        String problem = name == null ? "The target topic was removed."
                : !validDay(day) ? "This offset is outside the supported date range."
                : !day.atStartOfDay(clock.getZoneId()).toLocalDate().equals(day) ? "This date is skipped in the application time zone."
                : day.isBefore(source.date()) ? "The target date is before the source entry."
                : target.topicId() == source.topicId() && day.equals(source.date()) ? "The target is the source entry." : null;
        if (problem != null) {
            problems.add(new Row(target.topicId(), name, day, null, Action.BLOCKED, problem));
            return;
        }
        var cell = new Cell(target.topicId(), day);
        if (planned.containsKey(cell)) return;
        var ids = jdbc.queryForList("""
                SELECT id FROM entries WHERE topic_id = ? AND date_millis_ymd >= ? AND date_millis_ymd < ?
                ORDER BY date_millis_ymd, id LIMIT 2
                """, Long.class, target.topicId(), midnight(day), midnight(day.plusDays(1)));
        if (ids.size() > 1) {
            problems.add(new Row(target.topicId(), name, day, null, Action.BLOCKED, "More than one entry already exists for this topic and day."));
            return;
        }
        Long id = ids.isEmpty() ? null : ids.get(0);
        boolean linked = id != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_followups WHERE source_entry_id = ? AND target_entry_id = ?)
                """, Boolean.class, source.id(), id));
        planned.put(cell, new Row(target.topicId(), name, day, id, id == null ? Action.CREATE : linked ? Action.EXISTING : Action.LINK, null));
    }

    @Transactional
    public Result apply(long id, Selection selection) {
        // Acquire SQLite's write lock before rebuilding the preview. Entries and links commit together.
        jdbc.update("UPDATE entries SET date_millis_ymd = date_millis_ymd WHERE id = ?", id);
        var preview = preview(id, selection);
        if (!preview.ready() || !Objects.equals(selection.revision(), preview.revision())) {
            throw conflict("The plan changed. Preview it again before confirming.");
        }
        int created = 0;
        int linked = 0;
        int existing = 0;
        var applied = new ArrayList<Applied>();
        var changedTopics = new LinkedHashSet<Long>();
        for (Row row : preview.rows()) {
            if (row.action() == Action.EXISTING) {
                existing++;
                applied.add(new Applied(row.topicId(), row.topicName(), row.date(), row.entryId(), "Already linked", false));
                continue;
            }
            Long targetId = row.entryId();
            if (targetId == null) {
                var entry = new Entry();
                entry.setTopic(topics.getReferenceById(row.topicId()));
                entry.setDateMillisYmd(midnight(row.date()));
                entry.setStatus(0);
                targetId = entries.saveAndFlush(entry).getId();
                changedTopics.add(row.topicId());
                created++;
            }
            events.recordFollowup(preview.source().date(), id, targetId);
            linked++;
            applied.add(new Applied(row.topicId(), row.topicName(), row.date(), targetId,
                    row.entryId() == null ? "Created and linked" : "Linked", row.entryId() == null));
        }
        changedTopics.forEach(topicService::updateTopicStatus);
        return new Result(created, linked, existing, applied);
    }

    public boolean hasLinks(long id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_followups WHERE source_entry_id = ? OR target_entry_id = ?)
                """, Boolean.class, id, id));
    }

    public String topicDeletionProblem(long topicId) {
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM topic_followup_rules WHERE source_topic_id = ? OR target_topic_id = ?)
                """, Boolean.class, topicId, topicId))) return "Remove the rules using this topic in Follow-up rules before deleting it.";
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_followups f JOIN entries e
                    ON e.id = f.source_entry_id OR e.id = f.target_entry_id WHERE e.topic_id = ?)
                """, Boolean.class, topicId))) return "Remove this topic’s follow-up links in the related entry editors before deleting it.";
        return null;
    }

    public String moveProblem(long entryId, LocalDate date, List<Long> unlinking) {
        if (date == null) return hasLinks(entryId) ? "Linked follow-ups require an entry date." : null;
        var related = jdbc.query("""
                SELECT f.event_id, f.source_entry_id, other.date_millis_ymd
                FROM entry_followups f
                JOIN entries other ON other.id = CASE WHEN f.source_entry_id = ? THEN f.target_entry_id ELSE f.source_entry_id END
                WHERE f.source_entry_id = ? OR f.target_entry_id = ?
                """, (rs, i) -> {
                    if (unlinking != null && unlinking.contains(rs.getLong(1))) return false;
                    LocalDate other = day((Number) rs.getObject(3));
                    return other != null && (rs.getLong(2) == entryId ? date.isAfter(other) : date.isBefore(other));
                }, entryId, entryId, entryId);
        return related.contains(true) ? "This change would put a follow-up before its source. Move the related entry first or remove the link." : null;
    }

    private Source source(long id) {
        return jdbc.query("""
                SELECT e.topic_id, t.name, e.date_millis_ymd FROM entries e JOIN topics t ON t.id = e.topic_id WHERE e.id = ?
                """, (rs, i) -> new Source(id, rs.getLong(1), rs.getString(2), day((Number) rs.getObject(3))), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "The source entry was removed."));
    }

    private long midnight(LocalDate date) {
        return date.atStartOfDay(clock.getZoneId()).toInstant().toEpochMilli();
    }

    private LocalDate day(Number value) {
        return value == null ? null : Instant.ofEpochMilli(value.longValue()).atZone(clock.getZoneId()).toLocalDate();
    }

    private static void check(Destination target) {
        if (target == null || target.topicId() == null || target.topicId() < 1 || (target.days() == null) == (target.date() == null)) {
            throw bad("Choose a target topic and either a date or a day offset.");
        }
        if (target.days() != null && (target.days() < 0 || target.days() > MAX_DAYS)
                || target.date() != null && !validDay(target.date())) throw bad("Use a nonnegative offset or a date between years 1 and 9999.");
    }

    private static boolean validDay(LocalDate date) {
        return date.getYear() >= 1 && !date.isAfter(LAST_DATE);
    }

    private static String revision(String material) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
