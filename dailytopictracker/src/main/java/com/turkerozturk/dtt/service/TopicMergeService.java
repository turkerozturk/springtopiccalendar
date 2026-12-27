package com.turkerozturk.dtt.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.repository.EntryRepository;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ColumnMapRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TopicMergeService {
    private static final int PREVIEW_LIMIT = 100;

    private final JdbcTemplate jdbc;
    private final EntryRepository entries;
    private final TopicService topics;
    private final TopicTagService tags;
    private final EntryEventService events;
    private final EntryTimeMove timeMove;
    private final AppTimeZoneProvider timeZone;
    private final EntityManager entityManager;
    private final ObjectMapper json;

    public record Selection(Long sourceId, Long targetId,
                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through) {
        public boolean full() {
            return from == null && through == null;
        }
    }

    public record TopicLabel(long id, String name, String category) {}
    public record Preview(TopicLabel source, TopicLabel target, long moved, long collisions, long remaining,
                          List<Collision> examples, String revision) {}
    public record Collision(LocalDate date, long sourceEntryId, long targetEntryId) {}

    @Transactional(readOnly = true)
    public Preview preview(Selection selection) {
        return plan(selection).preview();
    }

    @Transactional
    @CacheEvict(cacheNames = "categoryStats", allEntries = true)
    public Preview merge(Selection selection, String revision) {
        var plan = plan(selection);
        if (!plan.preview().revision().equals(revision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The merge preview changed. Review it again.");
        }
        if (!selection.full() && plan.transfers().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No entries in the selected date range.");
        }

        var activeTimers = timeMove.activeEntryIds();
        var archives = new LinkedHashMap<Transfer, EntryArchive>();
        for (var transfer : plan.transfers()) {
            if (activeTimers.contains(transfer.entry().id())
                    || (transfer.survivor() != null && activeTimers.contains(transfer.survivor().id()))) {
                throw new ResponseStatusException(HttpStatus.LOCKED, "Stop the timers on the affected entries before merging.");
            }
            if (transfer.survivor() != null) {
                archives.put(transfer, archiveEntry(selection.sourceId(), transfer));
            }
        }
        var moves = plan.transfers().stream().filter(transfer -> transfer.survivor() == null)
                .map(transfer -> new Object[]{selection.targetId(), transfer.entry().id()}).toList();
        if (!moves.isEmpty()) {
            // Keep entry IDs, notes and event IDs for rows that can be moved without a collision.
            jdbc.batchUpdate("UPDATE entries SET topic_id = ? WHERE id = ?", moves);
        }

        archives.forEach((transfer, archive) -> {
            long oldId = transfer.entry().id();
            long survivorId = transfer.survivor().id();
            var survivor = entries.findById(survivorId).orElseThrow();
            var source = transfer.entry();
            try {
                if (source.durationSeconds() != null) {
                    long existing = survivor.getDurationSeconds() == null ? 0 : survivor.getDurationSeconds();
                    survivor.setDurationSeconds(Math.addExact(existing, source.durationSeconds()));
                }
                survivor.setDurationCount(Math.addExact(survivor.getDurationCount(), source.durationCount()));
            } catch (ArithmeticException overflow) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The merged entry would exceed the maximum duration or time-addition count.");
            }
            if (survivor.getNote() == null) {
                var note = new Note();
                note.setEntry(survivor);
                survivor.setNote(note);
            }
            survivor.getNote().setContent(append(survivor.getNote().getContent(),
                    "### Merged entry #" + oldId + "\n\n" + jsonBlock(archive)));
            entries.save(survivor);
            events.copyMemberships(oldId, survivorId);
            jdbc.update("""
                    INSERT INTO entry_context_topics (entry_id, topic_id, kind)
                    SELECT ?, topic_id, kind FROM entry_context_topics WHERE entry_id = ?
                    ON CONFLICT (entry_id, topic_id) DO NOTHING
                    """, survivorId, oldId);
            events.moveFollowupReferences(oldId, survivorId);
            jdbc.update("UPDATE entry_time_intervals SET entry_id = ? WHERE entry_id = ?", survivorId, oldId);
            entries.deleteById(oldId);
        });
        entries.flush();
        // Reload topics after the JDBC moves and ORM deletes. Topic eagerly loads its entries.
        entityManager.clear();

        if (selection.full()) {
            mergeTopicData(selection, plan.source(), plan.target());
            jdbc.update("""
                    INSERT INTO entry_context_topics (entry_id, topic_id, kind)
                    SELECT entry_id, ?, kind FROM entry_context_topics WHERE topic_id = ?
                    ON CONFLICT (entry_id, topic_id) DO NOTHING
                    """, selection.targetId(), selection.sourceId());
            jdbc.update("UPDATE loop_habit_links SET topic_id = ? WHERE topic_id = ?",
                    selection.targetId(), selection.sourceId());
            jdbc.update("""
                    INSERT INTO custom_topic_list_members (list_id, topic_id)
                    SELECT list_id, ? FROM custom_topic_list_members WHERE topic_id = ?
                    ON CONFLICT (list_id, topic_id) DO NOTHING
                    """, selection.targetId(), selection.sourceId());
            jdbc.update("UPDATE crontab SET topic_id = ? WHERE topic_id = ?",
                    selection.targetId(), selection.sourceId());
            jdbc.update("""
                    UPDATE topic_followup_rules
                    SET source_topic_id = CASE WHEN source_topic_id = ? THEN ? ELSE source_topic_id END,
                        target_topic_id = CASE WHEN target_topic_id = ? THEN ? ELSE target_topic_id END
                    WHERE source_topic_id = ? OR target_topic_id = ?
                    """, selection.sourceId(), selection.targetId(), selection.sourceId(), selection.targetId(),
                    selection.sourceId(), selection.sourceId());
            if (jdbc.update("""
                    DELETE FROM topics WHERE id = ?
                    AND NOT EXISTS (SELECT 1 FROM entries WHERE topic_id = ?)
                    """, selection.sourceId(), selection.sourceId()) != 1) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "The source topic still has entries.");
            }
        } else {
            topics.updateTopicStatus(selection.sourceId());
        }
        topics.updateTopicStatus(selection.targetId());
        return plan.preview();
    }

    public TopicLabel label(Long id) {
        return id == null ? null : topic(id).label();
    }

    private Plan plan(Selection selection) {
        if (selection.sourceId() == null || selection.targetId() == null
                || selection.sourceId().equals(selection.targetId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose two different topics.");
        }
        if (outsideSupportedYears(selection.from()) || outsideSupportedYears(selection.through())
                || (selection.from() != null && selection.through() != null && selection.from().isAfter(selection.through()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a valid date range.");
        }
        var source = topic(selection.sourceId());
        var target = topic(selection.targetId());
        var sourceRows = datedEntries(selection.sourceId());
        var survivors = new HashMap<LocalDate, EntryRow>();
        for (var entry : datedEntries(selection.targetId())) {
            if (entry.day() != null) survivors.putIfAbsent(entry.day(), entry);
        }

        var transfers = new ArrayList<Transfer>();
        var examples = new ArrayList<Collision>();
        long collisions = 0;
        for (var entry : sourceRows) {
            if (!selected(entry.day(), selection)) continue;
            EntryRow existing = entry.day() == null ? null : survivors.putIfAbsent(entry.day(), entry);
            transfers.add(new Transfer(entry, existing));
            if (existing != null) {
                collisions++;
                if (examples.size() < PREVIEW_LIMIT) {
                    examples.add(new Collision(entry.day(), entry.id(), existing.id()));
                }
            }
        }
        String revision = revision(List.of(selection, source.label(), target.label(), transfers, sourceRows.size()));
        var preview = new Preview(source.label(), target.label(), transfers.size() - collisions, collisions,
                sourceRows.size() - transfers.size(), examples, revision);
        return new Plan(source, target, transfers, preview);
    }

    private List<EntryRow> datedEntries(long topicId) {
        var zone = timeZone.getZoneId();
        return jdbc.query("""
                SELECT id, date_millis_ymd, status, duration_seconds, duration_count, weight_snapshot FROM entries WHERE topic_id = ?
                ORDER BY date_millis_ymd, id
                """, (row, number) -> {
                    long millis = row.getLong("date_millis_ymd");
                    Long timestamp = row.wasNull() ? null : millis;
                    LocalDate day = timestamp == null ? null : Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate();
                    int status = row.getInt("status");
                    Integer statusCode = row.wasNull() ? null : status;
                    long seconds = row.getLong("duration_seconds");
                    Long duration = row.wasNull() ? null : seconds;
                    return new EntryRow(row.getLong("id"), timestamp, day, statusCode, duration, row.getLong("duration_count"),
                            (Integer) row.getObject("weight_snapshot"));
                }, topicId);
    }

    private TopicData topic(long id) {
        return jdbc.query("""
                SELECT t.*, c.name AS category_name, c.category_group_number AS category_group_id, g.name AS category_group_name
                FROM topics t JOIN categories c ON c.id = t.category_id
                LEFT JOIN category_groups g ON g.id = c.category_group_number
                WHERE t.id = ?
                """, new ColumnMapRowMapper(), id).stream()
                .findFirst().map(row -> {
                    var values = new LinkedHashMap<>(row);
                    String description = (String) values.remove("description");
                    String title = (String) row.get("name");
                    return new TopicData(new TopicLabel(id, title == null || title.isBlank() ? "Untitled topic" : title,
                            (String) row.get("category_name")), description, values);
                }).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic #" + id + " no longer exists."));
    }

    private EntryArchive archiveEntry(long sourceTopicId, Transfer transfer) {
        var entry = transfer.entry();
        var contents = jdbc.query("SELECT id, content FROM notes WHERE entry_id = ?",
                (row, number) -> new NoteArchive(row.getLong("id"), row.getString("content")), entry.id());
        return new EntryArchive(sourceTopicId, entry.id(), entry.timestamp(), entry.day(), entry.status(), entry.durationSeconds(), entry.durationCount(), entry.snapshot(),
                contents.isEmpty() ? null : contents.get(0), events.eventsForArchive(entry.id()));
    }

    private void mergeTopicData(Selection selection, TopicData source, TopicData target) {
        var sourceTags = tags.tagsForTopic(selection.sourceId());
        var metadata = new LinkedHashMap<>(source.properties());
        metadata.put("tags", sourceTags);
        String description = "## Merged topic #" + source.label().id() + "\n\n"
                + (source.description() == null ? "" : source.description() + "\n\n") + jsonBlock(metadata);
        jdbc.update("UPDATE topics SET description = ? WHERE id = ?",
                append(target.description(), description), selection.targetId());
        tags.addTags(selection.targetId(), sourceTags);
    }

    private static boolean selected(LocalDate date, Selection selection) {
        return selection.full() || date != null
                && (selection.from() == null || !date.isBefore(selection.from()))
                && (selection.through() == null || !date.isAfter(selection.through()));
    }

    private static boolean outsideSupportedYears(LocalDate date) {
        return date != null && (date.getYear() < 1 || date.getYear() > 9999);
    }

    private static String append(String original, String addition) {
        return (original == null ? "" : original) + "\n\n" + addition;
    }

    private String jsonBlock(Object data) {
        try {
            return "```json\n" + json.writerWithDefaultPrettyPrinter().writeValueAsString(data) + "\n```";
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize merge archive", e);
        }
    }

    private String revision(Object data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(data)));
        } catch (JsonProcessingException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot fingerprint merge preview", e);
        }
    }

    private record TopicData(TopicLabel label, String description, Map<String, Object> properties) {}
    private record EntryRow(long id, Long timestamp, LocalDate day, Integer status, Long durationSeconds, long durationCount, Integer snapshot) {}
    private record Transfer(EntryRow entry, EntryRow survivor) {}
    private record Plan(TopicData source, TopicData target, List<Transfer> transfers, Preview preview) {}
    private record NoteArchive(long id, String content) {}
    private record EntryArchive(long sourceTopicId, long entryId, Long dateMillisYmd, LocalDate date, Integer status,
                                Long durationSeconds, long durationCount, Integer weightSnapshot, NoteArchive note, List<EntryEventService.Event> events) {}
}
