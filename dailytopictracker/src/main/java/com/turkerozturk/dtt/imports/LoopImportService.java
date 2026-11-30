package com.turkerozturk.dtt.imports;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.CategoryGroup;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.repository.CategoryGroupRepository;
import com.turkerozturk.dtt.repository.CategoryRepository;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.service.TopicService;
import com.turkerozturk.dtt.service.TopicTagService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class LoopImportService {
    private static final String DESTINATION = "Loop Habits";
    private static final List<String> TAGS = List.of("uhabits");
    private final JdbcTemplate jdbc;
    private final AppTimeZoneProvider timeZone;
    private final CategoryGroupRepository groups;
    private final CategoryRepository categories;
    private final TopicRepository topics;
    private final EntryRepository entries;
    private final TopicTagService tags;
    private final TopicService topicService;
    private final EntityManager entityManager;

    @Transactional(readOnly = true)
    public Preview preview(LoopBackupReader.Backup backup) {
        return plan(backup, timeZone.getZoneId()).preview;
    }

    @Transactional
    @CacheEvict(cacheNames = "categoryStats", allEntries = true)
    public Result apply(LoopBackupReader.Backup backup, Preview reviewed) {
        var zone = timeZone.getZoneId();
        var plan = plan(backup, zone);
        if (!plan.preview.equals(reviewed)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "DTT changed after the preview. Review the updated counts.");
        }
        Long destinationId = plan.preview.newTopics > 0 ? destination().getId() : null;
        var locations = new ArrayList<TopicLocation>();
        for (var item : plan.items) {
            Topic topic;
            long topicId;
            if (item.topicId == null) {
                topic = new Topic();
                topic.setName(item.habit.name());
                topic.setDescription(item.habit.description());
                topic.setCategory(categories.getReferenceById(destinationId));
                topicId = topics.save(topic).getId();
                jdbc.update("INSERT INTO loop_habit_links (source_key, topic_id) VALUES (?, ?)", item.habit.key(), topicId);
                tags.replaceTags(topicId, TAGS);
            } else {
                topicId = item.topicId;
                topic = topics.getReferenceById(topicId);
                tags.addTags(topicId, TAGS);
            }
            locations.add(new TopicLocation(topicId, item.name));
            for (var row : item.entries) {
                var entry = new Entry();
                entry.setTopic(topic);
                entry.setDateMillisYmd(row.day().atStartOfDay(zone).toInstant().toEpochMilli());
                entry.setStatus(row.status());
                if (!row.note().isEmpty()) {
                    var note = new Note();
                    note.setContent(row.note());
                    note.setEntry(entry);
                    entry.setNote(note);
                }
                entries.save(entry);
            }
            if (!item.entries.isEmpty()) {
                entries.flush();
                entityManager.clear();
                // Reload the Topic's activities before recalculating its date summaries.
                topicService.updateTopicStatus(topicId);
                topics.flush();
                entityManager.clear();
            }
        }
        return new Result(plan.preview.newTopics, plan.preview.newEntries, plan.preview.skippedEntries,
                plan.preview.ignoredRows, locations);
    }

    private Plan plan(LoopBackupReader.Backup backup, ZoneId zone) {
        var known = jdbc.query("""
                SELECT l.source_key, t.id, t.name
                FROM loop_habit_links l JOIN topics t ON t.id = l.topic_id
                """, rows -> {
            var links = new HashMap<String, TopicLocation>();
            while (rows.next()) {
                links.put(rows.getString(1), new TopicLocation(rows.getLong(2), rows.getString(3)));
            }
            return links;
        });
        Map<Long, Set<LocalDate>> dates = new HashMap<>();
        var items = new ArrayList<Work>();
        var summaries = new ArrayList<HabitPreview>();
        int newTopics = 0, newEntries = 0, skipped = 0;
        for (var habit : backup.habits()) {
            var linked = known.get(habit.key());
            Long topicId = linked == null ? null : linked.id;
            String name = linked == null || linked.name == null ? habit.name() : linked.name;
            Set<LocalDate> occupied = topicId == null ? new HashSet<>()
                    : dates.computeIfAbsent(topicId, id -> existingDates(id, zone));
            var toSave = habit.entries().stream().filter(row -> occupied.add(row.day())).toList();
            int conflicts = habit.entries().size() - toSave.size();
            if (topicId == null) newTopics++;
            newEntries += toSave.size();
            skipped += conflicts;
            items.add(new Work(habit, topicId, name, toSave));
            summaries.add(new HabitPreview(habit.name(), name, topicId, habit.numeric(), toSave.size(), conflicts));
        }
        return new Plan(new Preview(backup.version(), newTopics, newEntries, skipped, backup.ignoredRows(), summaries),
                items);
    }

    private Set<LocalDate> existingDates(long topicId, ZoneId zone) {
        return new HashSet<>(jdbc.query("""
                SELECT date_millis_ymd FROM entries WHERE topic_id = ? AND date_millis_ymd IS NOT NULL
                """, (rows, index) -> Instant.ofEpochMilli(rows.getLong(1)).atZone(zone).toLocalDate(), topicId));
    }

    private Category destination() {
        return categories.findByName(DESTINATION).orElseGet(() -> {
            var group = groups.findByName(DESTINATION).orElseGet(() -> {
                var created = new CategoryGroup(DESTINATION);
                created.setPriority(groups.findMaxPriority().orElse(0) + 1);
                created.setBackgroundColor("#f5f5f5");
                return groups.save(created);
            });
            var category = new Category(DESTINATION);
            category.setCategoryGroup(group);
            return categories.save(category);
        });
    }

    public record HabitPreview(String sourceName, String targetName, Long topicId, boolean numeric,
                               int newEntries, int skippedEntries) {}
    public record Preview(int version, int newTopics, int newEntries, int skippedEntries, int ignoredRows,
                          List<HabitPreview> habits) {}
    public record Result(int newTopics, int newEntries, int skippedEntries, int ignoredRows, List<TopicLocation> topics) {}
    public record TopicLocation(long id, String name) {}
    private record Work(LoopBackupReader.Habit habit, Long topicId, String name,
                        List<LoopBackupReader.Repetition> entries) {}
    private record Plan(Preview preview, List<Work> items) {}
}
