package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

@Service
@RequiredArgsConstructor
public class EntryEventService {
    private static final int EDGE_LIMIT = 80;
    private static final int EVENT_LIMIT = 100;
    private static final int LINK_LIMIT = 100;
    private static final int PICKER_PAGE_SIZE = 30;
    private final NamedParameterJdbcTemplate jdbc;
    private final AppTimeZoneProvider timeZone;

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordCommand(LocalDate date, List<Long> entryIds) {
        long eventId = jdbc.queryForObject("""
                INSERT INTO entry_events (event_date, source) VALUES (:date, 'quick_commands') RETURNING id
                """, Map.of("date", date.toString()), Long.class);
        addMembers(eventId, entryIds);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordFollowup(LocalDate date, long source, long target) {
        long eventId = jdbc.queryForObject("""
                INSERT INTO entry_events (event_date, source) VALUES (:date, 'follow_up') RETURNING id
                """, Map.of("date", date.toString()), Long.class);
        jdbc.update("""
                INSERT INTO entry_followups (event_id, source_entry_id, target_entry_id) VALUES (:event, :source, :target)
                """, Map.of("event", eventId, "source", source, "target", target));
        addMembers(eventId, List.of(source, target));
    }

    private void addMembers(long eventId, List<Long> entryIds) {
        jdbc.batchUpdate("INSERT INTO entry_event_members (event_id, entry_id) VALUES (:eventId, :entryId)",
                entryIds.stream().map(id -> new MapSqlParameterSource("eventId", eventId).addValue("entryId", id))
                        .toArray(MapSqlParameterSource[]::new));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void applyManualLinks(long entryId, LocalDate date, List<Long> targets, List<Long> removals) {
        if (targets.size() > LINK_LIMIT || removals.size() > LINK_LIMIT || targets.contains(entryId)
                || targets.stream().anyMatch(id -> id == null || id <= 0)
                || removals.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid entry links");
        }

        if (!removals.isEmpty()) {
            jdbc.update("""
                    DELETE FROM entry_events
                    WHERE source IN ('manual', 'follow_up') AND id IN (:removals)
                      AND id IN (SELECT event_id FROM entry_event_members WHERE entry_id = :entryId)
                    """, Map.of("entryId", entryId, "removals", removals));
        }

        for (long target : new LinkedHashSet<>(targets)) {
            var params = new MapSqlParameterSource("date", date.toString())
                    .addValue("entryId", entryId).addValue("target", target);
            var eventIds = jdbc.queryForList("""
                    INSERT INTO entry_events (event_date, source)
                    SELECT :date, 'manual'
                    WHERE EXISTS (SELECT 1 FROM entries WHERE id = :target)
                      AND NOT EXISTS (
                        SELECT 1 FROM entry_event_members own
                        JOIN entry_events ev ON ev.id = own.event_id AND ev.source = 'manual'
                        JOIN entry_event_members other ON other.event_id = own.event_id
                        WHERE own.entry_id = :entryId AND other.entry_id = :target
                      )
                    RETURNING id
                    """, params, Long.class);
            if (!eventIds.isEmpty()) {
                addMembers(eventIds.get(0), List.of(entryId, target));
            } else if (Boolean.FALSE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM entries WHERE id = :target)", params, Boolean.class))) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "A selected entry was deleted. Look it up again.");
            }
        }
    }

    private static final String CHOICE_COLUMNS = """
            SELECT e.id, e.date_millis_ymd, e.status, t.name AS topic_name, c.name AS category_name
            FROM entries e JOIN topics t ON t.id = e.topic_id JOIN categories c ON c.id = t.category_id
            """;

    public CandidatePage candidates(LocalDate day, String query, Long ownId, int page) {
        var params = new MapSqlParameterSource("start", midnight(day))
                .addValue("end", midnight(day.plusDays(1))).addValue("ownId", ownId);
        var rows = jdbc.query(CHOICE_COLUMNS + """
                WHERE e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                  AND (:ownId IS NULL OR e.id <> :ownId)
                """, params, (rs, row) -> choice(rs));

        String needle = CatalogText.fold(query.strip(), Locale.ROOT);
        var matches = rows.stream()
                .filter(row -> CatalogText.rank(CatalogText.fold(row.name(), Locale.ROOT), needle) >= 0)
                .sorted(Comparator.comparing((Choice row) -> CatalogText.fold(row.name(), Locale.ROOT))
                        .thenComparingLong(Choice::entryId))
                .skip((long) page * PICKER_PAGE_SIZE).limit(PICKER_PAGE_SIZE + 1L).toList();
        return new CandidatePage(matches.stream().limit(PICKER_PAGE_SIZE).toList(), matches.size() > PICKER_PAGE_SIZE);
    }

    public List<Choice> choices(List<Long> ids) {
        if (ids.isEmpty()) return List.of();
        return jdbc.query(CHOICE_COLUMNS + " WHERE e.id IN (:ids) ORDER BY e.id",
                Map.of("ids", ids.stream().limit(LINK_LIMIT).toList()), (rs, row) -> choice(rs));
    }

    private Choice choice(ResultSet rs) throws SQLException {
        int status = rs.getInt("status");
        Integer statusCode = rs.wasNull() ? null : status;
        return new Choice(rs.getLong("id"), entryDate(rs), statusCode,
                title(rs, "topic_name"), rs.getString("category_name"));
    }

    private long midnight(LocalDate day) {
        return day.atStartOfDay(timeZone.getZoneId()).toInstant().toEpochMilli();
    }

    private LocalDate entryDate(ResultSet rs) throws SQLException {
        long millis = rs.getLong("date_millis_ymd");
        return rs.wasNull() ? null : Instant.ofEpochMilli(millis).atZone(timeZone.getZoneId()).toLocalDate();
    }

    public Set<Long> withRelatedEntries(List<Long> entryIds) {
        if (entryIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT own.entry_id FROM entry_event_members own
                WHERE own.entry_id IN (:entryIds)
                  AND EXISTS (SELECT 1 FROM entry_event_members other
                      WHERE other.event_id = own.event_id AND other.entry_id <> own.entry_id)
                """, Map.of("entryIds", entryIds), Long.class));
    }

    public List<Event> relatedToEntry(long entryId) {
        return loadEvents("""
                SELECT own.event_id AS id FROM entry_event_members own WHERE own.entry_id = :entryId
                  AND EXISTS (SELECT 1 FROM entry_event_members other
                      WHERE other.event_id = own.event_id AND other.entry_id <> :entryId)
                """, new MapSqlParameterSource("entryId", entryId), entryId);
    }

    public List<FollowupPair> followupsBefore(long before, int limit) {
        return jdbc.query("""
                SELECT f.event_id,
                       source.id AS source_id, st.id AS source_topic_id, st.name AS source_name, source.date_millis_ymd AS source_date,
                       target.id AS target_id, tt.id AS target_topic_id, tt.name AS target_name, target.date_millis_ymd AS target_date
                FROM entry_followups f
                JOIN entries source ON source.id = f.source_entry_id
                JOIN topics st ON st.id = source.topic_id
                JOIN entries target ON target.id = f.target_entry_id
                JOIN topics tt ON tt.id = target.topic_id
                WHERE f.event_id < :before
                ORDER BY f.event_id DESC
                LIMIT :limit
                """, Map.of("before", before, "limit", limit), (rs, row) ->
                new FollowupPair(rs.getLong("event_id"), followupMember(rs, "source"), followupMember(rs, "target")));
    }

    private Member followupMember(ResultSet rs, String side) throws SQLException {
        long millis = rs.getLong(side + "_date");
        LocalDate date = rs.wasNull() ? null : Instant.ofEpochMilli(millis).atZone(timeZone.getZoneId()).toLocalDate();
        return new Member(rs.getLong(side + "_id"), rs.getLong(side + "_topic_id"), title(rs, side + "_name"), date);
    }

    List<Event> eventsForArchive(long entryId) {
        return loadEvents("SELECT event_id AS id FROM entry_event_members WHERE entry_id = :entryId",
                new MapSqlParameterSource("entryId", entryId), null);
    }

    void copyMemberships(long sourceEntryId, long targetEntryId) {
        // Add the replacement before the source is deleted so the manual-event cleanup trigger sees both members.
        jdbc.update("""
                INSERT INTO entry_event_members (event_id, entry_id)
                SELECT event_id, :target FROM entry_event_members WHERE entry_id = :source
                ON CONFLICT (event_id, entry_id) DO NOTHING
                """, Map.of("source", sourceEntryId, "target", targetEntryId));
    }

    void moveFollowupReferences(long oldId, long replacement) {
        var ids = Map.of("old", oldId, "replacement", replacement);
        jdbc.update("""
                DELETE FROM entry_events WHERE id IN (
                    SELECT f.event_id FROM entry_followups f
                    WHERE (f.source_entry_id = :old OR f.target_entry_id = :old) AND
                      (f.source_entry_id = :replacement OR f.target_entry_id = :replacement OR EXISTS (
                        SELECT 1 FROM entry_followups other
                        WHERE other.source_entry_id = CASE WHEN f.source_entry_id = :old THEN :replacement ELSE f.source_entry_id END
                        AND other.target_entry_id = CASE WHEN f.target_entry_id = :old THEN :replacement ELSE f.target_entry_id END
                      ))
                )
                """, ids);
        jdbc.update("""
                UPDATE entry_followups SET
                    source_entry_id = CASE WHEN source_entry_id = :old THEN :replacement ELSE source_entry_id END,
                    target_entry_id = CASE WHEN target_entry_id = :old THEN :replacement ELSE target_entry_id END
                WHERE source_entry_id = :old OR target_entry_id = :old
                """, ids);
    }

    public Network network(Long focus, LocalDate from, LocalDate to) {
        var parameters = dateParameters(from, to).addValue("focus", focus).addValue("limit", EDGE_LIMIT + 1);
        List<Edge> edges = jdbc.query("""
                SELECT ta.id AS first_id, ta.name AS first_name, tb.id AS second_id, tb.name AS second_name,
                       COUNT(DISTINCT ev.id) AS weight
                FROM entry_events ev
                JOIN entry_event_members a ON a.event_id = ev.id
                JOIN entries ea ON ea.id = a.entry_id
                JOIN topics ta ON ta.id = ea.topic_id
                JOIN entry_event_members b ON b.event_id = ev.id
                JOIN entries eb ON eb.id = b.entry_id AND ea.topic_id < eb.topic_id
                JOIN topics tb ON tb.id = eb.topic_id
                WHERE (:fromDate IS NULL OR ev.event_date >= :fromDate)
                  AND (:toDate IS NULL OR ev.event_date <= :toDate)
                  AND (:focus IS NULL OR ta.id = :focus OR tb.id = :focus)
                GROUP BY ta.id, ta.name, tb.id, tb.name
                ORDER BY weight DESC, ta.id, tb.id
                LIMIT :limit
                """, parameters, (rs, row) -> new Edge(rs.getLong("first_id"), title(rs, "first_name"),
                rs.getLong("second_id"), title(rs, "second_name"), rs.getLong("weight")));
        return new Network(edges.stream().limit(EDGE_LIMIT).toList(), edges.size() > EDGE_LIMIT);
    }

    public EventHistory sharedEvents(long first, long second, LocalDate from, LocalDate to) {
        var parameters = dateParameters(from, to).addValue("first", first).addValue("second", second)
                .addValue("limit", EVENT_LIMIT + 1);
        List<Event> events = loadEvents("""
                SELECT ev.id FROM entry_events ev
                WHERE (:fromDate IS NULL OR ev.event_date >= :fromDate)
                  AND (:toDate IS NULL OR ev.event_date <= :toDate)
                  AND EXISTS (SELECT 1 FROM entry_event_members a JOIN entries e ON e.id = a.entry_id
                      WHERE a.event_id = ev.id AND e.topic_id = :first)
                  AND EXISTS (SELECT 1 FROM entry_event_members b JOIN entries e ON e.id = b.entry_id
                      WHERE b.event_id = ev.id AND e.topic_id = :second)
                ORDER BY ev.event_date DESC, ev.id DESC
                LIMIT :limit
                """, parameters, null);
        return new EventHistory(events.stream().limit(EVENT_LIMIT).toList(), events.size() > EVENT_LIMIT);
    }

    private List<Event> loadEvents(String ids, MapSqlParameterSource parameters, Long omitEntry) {
        parameters.addValue("omitEntry", omitEntry);
        return jdbc.query("""
                WITH selected AS (%s)
                SELECT ev.id, ev.event_date, ev.source, e.id AS entry_id, e.date_millis_ymd,
                       t.id AS topic_id, t.name AS topic_name, f.source_entry_id AS followup_source
                FROM selected s
                JOIN entry_events ev ON ev.id = s.id
                LEFT JOIN entry_followups f ON f.event_id = ev.id
                JOIN entry_event_members m ON m.event_id = ev.id
                JOIN entries e ON e.id = m.entry_id
                JOIN topics t ON t.id = e.topic_id
                WHERE (:omitEntry IS NULL OR e.id <> :omitEntry)
                ORDER BY ev.event_date DESC, ev.id DESC, t.name, t.id, e.id
                """.formatted(ids), parameters, rs -> {
            Map<Long, Event> result = new LinkedHashMap<>();
            while (rs.next()) {
                long eventId = rs.getLong("id");
                Event event = result.get(eventId);
                if (event == null) {
                    long source = rs.getLong("followup_source");
                    Long followupSource = rs.wasNull() ? null : source;
                    event = new Event(eventId, LocalDate.parse(rs.getString("event_date")), rs.getString("source"),
                            new ArrayList<>(), followupSource);
                    result.put(eventId, event);
                }
                event.members().add(new Member(rs.getLong("entry_id"), rs.getLong("topic_id"), title(rs, "topic_name"), entryDate(rs)));
            }
            return List.copyOf(result.values());
        });
    }

    private static MapSqlParameterSource dateParameters(LocalDate from, LocalDate to) {
        return new MapSqlParameterSource("fromDate", from == null ? null : from.toString())
                .addValue("toDate", to == null ? null : to.toString());
    }

    private static String title(ResultSet rs, String column) throws SQLException {
        String name = rs.getString(column);
        return name == null || name.isBlank() ? "Untitled topic" : name;
    }

    public record Choice(long entryId, LocalDate date, Integer status, String name, String categoryName) {}
    public record CandidatePage(List<Choice> entries, boolean hasNext) {}
    public record Member(long entryId, long topicId, String name, LocalDate date) {}
    public record FollowupPair(long id, Member source, Member target) {}
    public record Event(long id, LocalDate date, String source, List<Member> members, Long followupSource) {}
    public record Edge(long firstId, String firstName, long secondId, String secondName, long events) {}
    public record Network(List<Edge> edges, boolean truncated) {}
    public record EventHistory(List<Event> events, boolean truncated) {}
}
