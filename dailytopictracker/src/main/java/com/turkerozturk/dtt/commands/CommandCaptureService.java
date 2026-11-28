package com.turkerozturk.dtt.commands;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.CategoryGroup;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.repository.CategoryGroupRepository;
import com.turkerozturk.dtt.repository.CategoryRepository;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class CommandCaptureService {
    public static final String ARCHIVE_SETTING = "commands.rawTopicName";
    public static final String DEFAULT_ARCHIVE = "Raw Commands";
    private static final String UNCATEGORIZED = "Uncategorized";

    private final CommandParser parser;
    private final AppTimeZoneProvider timeZone;
    private final SettingHelper settings;
    private final JdbcTemplate jdbc;
    private final TopicRepository topics;
    private final EntryRepository entries;
    private final CategoryRepository categories;
    private final CategoryGroupRepository groups;
    private final TopicService topicService;

    @Transactional(readOnly = true)
    public Preview preview(String raw) {
        Plan plan = plan(raw);
        var seen = new HashSet<EntryKey>();
        List<PreviewLine> lines = plan.lines().stream().map(line -> {
            List<PreviewTarget> targets = line.targets().entrySet().stream().map(item -> {
                EntryKey key = new EntryKey(item.getKey(), line.date());
                Long entryId = plan.existing().get(key);
                var related = line.targets().keySet().stream().filter(other -> !other.equals(item.getKey()))
                        .map(Target::name).toList();
                boolean appends = !seen.add(key) || entryId != null;
                return new PreviewTarget(item.getKey().name(), item.getKey().id(), entryId, appends,
                        item.getValue(), CommandParser.measurements(item.getValue()), related);
            }).toList();
            return new PreviewLine(line.number(), line.date(), line.status(), targets);
        }).toList();
        return new Preview(lines, plan.problems(), plan.archive().topic().name(), plan.archive().date());
    }

    @Transactional
    public Saved capture(String raw, LocalDate expectedToday) {
        Plan plan = plan(raw);
        if (expectedToday != null && !expectedToday.equals(plan.archive().date())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Today has changed. Refresh the preview.");
        }
        if (!plan.problems().isEmpty() || plan.lines().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Review the command preview before saving");
        }

        Map<Target, Topic> resolvedTopics = new LinkedHashMap<>();
        Category fallback = null;
        for (EntryKey key : plan.existing().keySet()) {
            Target target = key.topic();
            if (resolvedTopics.containsKey(target)) continue;
            Topic topic;
            if (target.id() != null) {
                topic = topics.getReferenceById(target.id());
            } else {
                if (fallback == null) fallback = uncategorized();
                topic = new Topic();
                topic.setName(target.name());
                topic.setCategory(fallback);
                topic = topics.save(topic);
            }
            resolvedTopics.put(target, topic);
        }

        Map<EntryKey, Entry> saved = new LinkedHashMap<>();
        // Allocate the entries before writing notes, so cross-references also work for new topics and dates.
        plan.existing().forEach((key, id) -> {
            Entry entry = id == null ? new Entry() : entries.findById(id).orElseThrow();
            if (id == null) {
                entry.setTopic(resolvedTopics.get(key.topic()));
                entry.setDateMillisYmd(midnight(key.date()));
                entry.setStatus(0);
                attachNote(entry);
                entry = entries.save(entry);
            }
            saved.put(key, entry);
        });

        for (ResolvedLine line : plan.lines()) {
            line.targets().forEach((topic, content) -> {
                Entry entry = saved.get(new EntryKey(topic, line.date()));
                entry.setStatus(line.status());
                var related = line.targets().keySet().stream().filter(other -> !other.equals(topic))
                        .map(other -> reference(other.name(), saved.get(new EntryKey(other, line.date())))).toList();
                if (!related.isEmpty()) {
                    content = join(content, "Related: " + String.join(" · ", related));
                }
                append(entry, content);
            });
        }

        Entry archive = saved.get(plan.archive());
        append(archive, raw);

        entries.flush();
        resolvedTopics.values().forEach(topic -> topicService.updateTopicStatus(topic.getId()));
        List<SavedEntry> results = saved.entrySet().stream().filter(pair -> !pair.getKey().equals(plan.archive())
                        || plan.lines().stream().anyMatch(line -> line.date().equals(pair.getKey().date())
                        && line.targets().containsKey(pair.getKey().topic())))
                .map(pair -> result(pair.getKey(), pair.getValue())).toList();
        return new Saved(results, result(plan.archive(), archive));
    }

    private Plan plan(String raw) {
        LocalDate today = LocalDate.now(timeZone.getZoneId());
        var parsed = parser.parse(raw, today);
        var problems = new ArrayList<>(parsed.problems());
        String archiveName = settings.get(ARCHIVE_SETTING, DEFAULT_ARCHIVE).strip();
        var known = new LinkedHashMap<String, List<Target>>();
        if (!parsed.lines().isEmpty()) {
            jdbc.query("SELECT id, name FROM topics WHERE name IS NOT NULL ORDER BY id", rows -> {
                var topic = new Target(rows.getLong("id"), rows.getString("name"));
                known.computeIfAbsent(CommandParser.titleKey(topic.name()).replace(" ", ""), ignored -> new ArrayList<>()).add(topic);
            });
        }
        var created = new LinkedHashMap<String, Target>();
        Target archive = resolve(archiveName, known, created, problems, 0);
        if (archive == null) archive = new Target(null, archiveName);
        EntryKey archiveKey = new EntryKey(archive, today);
        var lines = new ArrayList<ResolvedLine>();
        var existing = new LinkedHashMap<EntryKey, Long>();
        for (var line : parsed.lines()) {
            var targets = new LinkedHashMap<Target, String>();
            for (var mention : line.topics()) {
                Target topic = resolve(mention.name(), known, created, problems, line.number());
                if (topic == null) continue;
                targets.merge(topic, mention.note(), CommandCaptureService::join);
                loadEntry(new EntryKey(topic, line.date()), existing, problems, line.number());
            }
            lines.add(new ResolvedLine(line.number(), line.date(), line.status(), targets));
        }
        if (!lines.isEmpty()) loadEntry(archiveKey, existing, problems, 0);
        return new Plan(lines, existing, archiveKey, problems);
    }

    private static Target resolve(String name, Map<String, List<Target>> known, Map<String, Target> created,
                                  List<CommandParser.Problem> problems, int line) {
        String key = CommandParser.titleKey(name);
        var matches = known.getOrDefault(key.replace(" ", ""), List.of());
        if (matches.isEmpty()) return created.computeIfAbsent(key, ignored -> new Target(null, name));
        if (matches.size() == 1) return matches.get(0);
        var exact = matches.stream().filter(topic -> topic.name().equals(name)).toList();
        if (exact.size() == 1) return exact.get(0);
        var sameWords = matches.stream().filter(topic -> CommandParser.titleKey(topic.name()).equals(key)).toList();
        if (sameWords.size() == 1) return sameWords.get(0);
        problems.add(new CommandParser.Problem(line, "Ambiguous topic: " + name + ". Check duplicate topic names."));
        return null;
    }

    private void loadEntry(EntryKey key, Map<EntryKey, Long> existing, List<CommandParser.Problem> problems, int line) {
        if (existing.containsKey(key)) return;
        Long id = null;
        if (key.topic().id() != null) {
            // Older databases may have timestamps other than midnight. Match the entire local day.
            var ids = jdbc.queryForList("""
                    SELECT id FROM entries WHERE topic_id = ? AND date_millis_ymd >= ? AND date_millis_ymd < ? LIMIT 2
                    """, Long.class, key.topic().id(), midnight(key.date()), midnight(key.date().plusDays(1)));
            if (ids.size() > 1) {
                problems.add(new CommandParser.Problem(line, "Multiple entries for " + key.topic().name()
                        + " on " + key.date() + ". Resolve them before saving."));
            }
            if (!ids.isEmpty()) id = ids.get(0);
        }
        existing.put(key, id);
    }

    private Category uncategorized() {
        // Category names are globally unique. Reuse an existing category without moving it or changing its archive flag.
        return categories.findByName(UNCATEGORIZED).orElseGet(() -> {
            CategoryGroup group = groups.findByName(UNCATEGORIZED).orElseGet(() -> {
                var next = new CategoryGroup();
                next.setName(UNCATEGORIZED);
                next.setPriority(groups.findMaxPriority().orElse(0) + 1);
                next.setBackgroundColor("#f5f5f5");
                return groups.save(next);
            });
            var category = new Category(UNCATEGORIZED);
            category.setCategoryGroup(group);
            return categories.save(category);
        });
    }

    private long midnight(LocalDate date) {
        return date.atStartOfDay(timeZone.getZoneId()).toInstant().toEpochMilli();
    }

    private static void attachNote(Entry entry) {
        if (entry.getNote() != null) return;
        var note = new Note();
        note.setEntry(entry);
        note.setContent("");
        entry.setNote(note);
    }

    private void append(Entry entry, String content) {
        if (content.isEmpty()) return;
        boolean missingNote = entry.getNote() == null;
        attachNote(entry);
        entry.getNote().setContent(join(entry.getNote().getContent(), content));
        // Cascade a newly attached note on older entries that were created without one.
        if (missingNote) entries.save(entry);
    }

    private static String join(String first, String second) {
        if (first == null || first.isEmpty()) return second;
        return second.isEmpty() ? first : first + "\n" + second;
    }

    private static String reference(String name, Entry entry) {
        String label = name.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]");
        return "[" + label + "](/topics/" + entry.getTopic().getId() + ") ([entry](/entries/edit/" + entry.getId() + "))";
    }

    private static SavedEntry result(EntryKey key, Entry entry) {
        return new SavedEntry(key.topic().name(), key.date(), entry.getTopic().getId(), entry.getId());
    }

    private record Target(Long id, String name) {}
    private record EntryKey(Target topic, LocalDate date) {}
    private record ResolvedLine(int number, LocalDate date, int status, Map<Target, String> targets) {}
    private record Plan(List<ResolvedLine> lines, Map<EntryKey, Long> existing, EntryKey archive,
                        List<CommandParser.Problem> problems) {}

    public record Preview(List<PreviewLine> lines, List<CommandParser.Problem> problems, String archiveTopic, LocalDate archiveDate) {}
    public record PreviewLine(int number, LocalDate date, int status, List<PreviewTarget> targets) {}
    public record PreviewTarget(String name, Long topicId, Long entryId, boolean appends, String note,
                                List<CommandParser.Measurement> measurements, List<String> related) {}
    public record Saved(List<SavedEntry> entries, SavedEntry archive) {}
    public record SavedEntry(String name, LocalDate date, long topicId, long entryId) {}
}
