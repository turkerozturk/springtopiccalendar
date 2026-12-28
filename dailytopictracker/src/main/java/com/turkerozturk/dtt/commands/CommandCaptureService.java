package com.turkerozturk.dtt.commands;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.CategoryGroup;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.game.TopicMoves;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.helper.FoodParser;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.repository.CategoryGroupRepository;
import com.turkerozturk.dtt.repository.CategoryRepository;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.service.TopicService;
import com.turkerozturk.dtt.service.EntryEventService;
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
    private final EntryEventService events;
    private final TopicMoves moves;
    private final EntryTimeMove timers;

    public LocalDate today() {
        return LocalDate.now(timeZone.getZoneId());
    }

    @Transactional(readOnly = true)
    public Preview preview(String raw, LocalDate referenceDate, boolean sentences, boolean values) {
        return preview(plan(raw, effectiveDate(referenceDate), sentences, values));
    }

    public record ValueTopic(long id, String name, boolean food) {}

    // Use the same catalog as the command resolver. Never send descriptions to the editor.
    public List<ValueTopic> valueTopics() {
        return jdbc.query("""
                SELECT id, name, CASE WHEN lower(substr(description,1,5))='#food' THEN description END AS food
                FROM topics WHERE name IS NOT NULL ORDER BY id
                """, (r, i) -> new ValueTopic(r.getLong("id"), r.getString("name"), FoodParser.marked(r.getString("food"))));
    }

    private Preview preview(Plan plan) {
        var seen = new HashSet<EntryKey>();
        List<PreviewLine> lines = plan.lines().stream().map(line -> {
            List<PreviewTarget> targets = line.targets().entrySet().stream().map(item -> {
                EntryKey key = new EntryKey(item.getKey(), line.date());
                Long entryId = plan.existing().get(key);
                var related = line.targets().keySet().stream().filter(other -> !other.equals(item.getKey()))
                        .map(Target::name).toList();
                boolean appends = !seen.add(key) || entryId != null;
                return new PreviewTarget(item.getKey().name(), item.getKey().id(), entryId, appends,
                        item.getValue(), line.change() == null && !plan.valueMode()
                                ? CommandParser.measurements(item.getValue()) : List.of(), related,
                        line.values().get(item.getKey()));
            }).toList();
            return new PreviewLine(line.number(), line.date(), line.status(), targets, line.change());
        }).toList();
        return new Preview(lines, plan.problems(), plan.archive().topic().name(), plan.archive().date());
    }

    @Transactional
    public Saved capture(String raw, LocalDate referenceDate, LocalDate expectedReferenceDate,
                         boolean sentences, boolean values, Preview approved) {
        LocalDate date = effectiveDate(referenceDate);
        if (expectedReferenceDate != null && !expectedReferenceDate.equals(date)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The reference date changed. Refresh the preview.");
        }
        // Acquire the SQLite write lock before comparing the approved totals and next steps.
        if (sentences || values) jdbc.update("UPDATE entries SET duration_seconds=duration_seconds WHERE 0");
        Plan plan = plan(raw, date, sentences, values);
        if (!plan.problems().isEmpty() || plan.lines().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Review the command preview before saving");
        }
        if ((sentences || values) && !preview(plan).equals(approved)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The command preview changed. Review it again.");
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
        // Allocate entries before recording event membership for newly created topics.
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
                if (line.change() != null) {
                    var change = line.change();
                    if (change.seconds() > 0) {
                        entry.setDurationSeconds(Math.addExact(entry.getDurationSeconds() == null ? 0L
                                : entry.getDurationSeconds(), change.seconds()));
                        entry.setDurationCount(Math.incrementExact(entry.getDurationCount()));
                    }
                    if (change.nextStep() != null) {
                        moves.setStep(entry.getTopic().getId(), change.revision(), change.nextStep());
                    }
                }
                var calculation = line.values().get(topic);
                if (calculation == null) {
                    append(entry, content);
                } else {
                    boolean missingNote = entry.getNote() == null;
                    attachNote(entry);
                    entry.getNote().setContent(calculation.update(entry.getNote().getContent()));
                    if (missingNote) entries.save(entry);
                }
            });
            events.recordCommand(line.date(), line.targets().keySet().stream()
                    .map(topic -> saved.get(new EntryKey(topic, line.date())).getId()).toList());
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

    private LocalDate effectiveDate(LocalDate referenceDate) {
        LocalDate date = referenceDate == null ? today() : referenceDate;
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reference date.");
        }
        return date;
    }

    private Plan plan(String raw, LocalDate referenceDate, boolean sentences, boolean values) {
        if (sentences && values) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        var food = new HashSet<Long>();
        var firstLines = new LinkedHashMap<EntryKey, String>();
        var parsed = parser.parse(raw, referenceDate, sentences);
        var problems = new ArrayList<>(parsed.problems());
        String archiveName = settings.get(ARCHIVE_SETTING, DEFAULT_ARCHIVE).strip();
        var known = new LinkedHashMap<String, List<Target>>();
        var byId = new LinkedHashMap<Long, Target>();
        if (!parsed.lines().isEmpty()) {
            var catalog = values ? valueTopics() : jdbc.query(
                    "SELECT id, name FROM topics WHERE name IS NOT NULL ORDER BY id",
                    (r, i) -> new ValueTopic(r.getLong(1), r.getString(2), false));
            for (var row : catalog) {
                if (row.food()) food.add(row.id());
                var topic = new Target(row.id(), row.name());
                byId.put(topic.id(), topic);
                known.computeIfAbsent(CommandParser.titleKey(topic.name()).replace(" ", ""), ignored -> new ArrayList<>()).add(topic);
            }
        }
        var created = new LinkedHashMap<String, Target>();
        Target archive = resolve(archiveName, known, created, problems, 0);
        if (archive == null) archive = new Target(null, archiveName);
        EntryKey archiveKey = new EntryKey(archive, referenceDate);
        var lines = new ArrayList<ResolvedLine>();
        var sentenceKeys = new HashSet<EntryKey>();
        var stepTopics = new HashSet<Target>();
        var existing = new LinkedHashMap<EntryKey, Long>();
        for (var line : parsed.lines()) {
            var targets = new LinkedHashMap<Target, String>();
            for (var mention : line.topics()) {
                Target topic;
                if (mention.topicId() == null) {
                    topic = resolve(mention.name(), known, created, problems, line.number());
                } else {
                    topic = byId.get(mention.topicId());
                    if (topic == null) problems.add(new CommandParser.Problem(line.number(),
                            "This topic no longer exists: " + mention.name()));
                }
                if (topic == null) continue;
                targets.merge(topic, mention.note(), CommandCaptureService::join);
                loadEntry(new EntryKey(topic, line.date()), existing, problems, line.number());
            }
            int status = line.status();
            Change change = null;
            if (sentences && !targets.isEmpty()) {
                Target target = targets.keySet().iterator().next();
                var key = new EntryKey(target, line.date());
                if (!sentenceKeys.add(key) || line.nextStep() != null && !stepTopics.add(target)) {
                    problems.add(new CommandParser.Problem(line.number(), "Use one sentence per topic and day."));
                }
                var entryId = existing.get(key);
                Long previousSeconds = null;
                if (entryId != null) {
                    var entry = entries.findById(entryId).orElseThrow();
                    previousSeconds = entry.getDurationSeconds();
                    if (status == 0 && entry.getStatus() != null) status = entry.getStatus();
                    if (line.seconds() > 0 && (timers.active(entryId) || entry.getDurationCount() == Long.MAX_VALUE
                            || previousSeconds != null && previousSeconds > Long.MAX_VALUE - line.seconds())) {
                        problems.add(new CommandParser.Problem(line.number(), "Stop any running timer and check the time total."));
                    }
                }
                var move = line.nextStep() == null || target.id() == null ? null : moves.get(target.id());
                change = new Change(line.seconds(), previousSeconds, line.nextStep(),
                        move == null ? "" : move.nextStep(), move == null ? 0L : move.moveRevision());
            }
            Map<Target, CommandValues.Calculation> calculations = new LinkedHashMap<>();
            if (values) {
                targets.forEach((topic, content) -> {
                    if (content.isBlank()) return;
                    var key = new EntryKey(topic, line.date());
                    String previous = firstLines.computeIfAbsent(key, k -> savedFirstLine(existing.get(k)));
                    try {
                        var calculation = CommandValues.calculate(food.contains(topic.id()), previous, content);
                        if (calculation != null) {
                            calculations.put(topic, calculation);
                            firstLines.put(key, calculation.after());
                        } else if (previous.isEmpty()) {
                            firstLines.put(key, CommandValues.first(content));
                        }
                    } catch (IllegalArgumentException invalid) {
                        problems.add(new CommandParser.Problem(line.number(), topic.name() + " · " + invalid.getMessage()));
                    }
                });
            }
            lines.add(new ResolvedLine(line.number(), line.date(), status, targets, change, calculations));
        }
        if (!lines.isEmpty()) loadEntry(archiveKey, existing, problems, 0);
        return new Plan(lines, existing, archiveKey, problems, values);
    }

    private String savedFirstLine(Long entryId) {
        if (entryId == null) return "";
        return jdbc.query("SELECT content FROM notes WHERE entry_id = ?",
                (rs, i) -> CommandValues.first(rs.getString(1)), entryId).stream().findFirst().orElse("");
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

    @Transactional
    public long createUncategorizedTopic(String name) {
        var topic = new Topic();
        topic.setName(name);
        topic.setCategory(uncategorized());
        return topics.save(topic).getId();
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

    private static SavedEntry result(EntryKey key, Entry entry) {
        return new SavedEntry(key.topic().name(), key.date(), entry.getTopic().getId(), entry.getId());
    }

    private record Target(Long id, String name) {}
    private record EntryKey(Target topic, LocalDate date) {}
    private record ResolvedLine(int number, LocalDate date, int status, Map<Target, String> targets, Change change,
                                Map<Target, CommandValues.Calculation> values) {}
    private record Plan(List<ResolvedLine> lines, Map<EntryKey, Long> existing, EntryKey archive,
                        List<CommandParser.Problem> problems, boolean valueMode) {}

    public record Preview(List<PreviewLine> lines, List<CommandParser.Problem> problems, String archiveTopic, LocalDate archiveDate) {}
    public record Change(long seconds, Long previousSeconds, String nextStep, String previousStep, long revision) {}
    public record PreviewLine(int number, LocalDate date, int status, List<PreviewTarget> targets, Change change) {}
    public record PreviewTarget(String name, Long topicId, Long entryId, boolean appends, String note,
                                List<CommandParser.Measurement> measurements, List<String> related,
                                CommandValues.Calculation value) {}
    public record Saved(List<SavedEntry> entries, SavedEntry archive) {}
    public record SavedEntry(String name, LocalDate date, long topicId, long entryId) {}
}
