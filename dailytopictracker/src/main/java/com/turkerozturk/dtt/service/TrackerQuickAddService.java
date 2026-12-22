package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.repository.CategoryRepository;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

@Service
public class TrackerQuickAddService {
    private final TopicListService catalog;
    private final TopicRepository topics;
    private final CategoryRepository categories;
    private final EntryRepository entries;
    private final TopicService topicService;
    private final CustomTopicListService lists;
    private final AppTimeZoneProvider clock;
    private final JdbcTemplate jdbc;
    private final Locale locale;
    private final IdleClock idleClock;
    private final EntryTimeCredits timeCredits;
    private final TimerDaySettings days;

    public TrackerQuickAddService(TopicListService catalog, TopicRepository topics, CategoryRepository categories,
                                  EntryRepository entries, TopicService topicService, CustomTopicListService lists,
                                  AppTimeZoneProvider clock, JdbcTemplate jdbc, IdleClock idleClock, EntryTimeCredits timeCredits, TimerDaySettings days, @Value("${app.locale:en}") String language) {
        this.catalog = catalog;
        this.topics = topics;
        this.categories = categories;
        this.entries = entries;
        this.topicService = topicService;
        this.lists = lists;
        this.clock = clock;
        this.jdbc = jdbc;
        this.idleClock = idleClock;
        this.timeCredits = timeCredits;
        this.days = days;
        this.locale = Locale.forLanguageTag(language);
    }

    public List<Match> search(String query) {
        String name = validName(query);
        String folded = CatalogText.fold(name, locale);
        return catalog.quickSearch(name).stream()
                .map(row -> new Match(row.id(), row.name(), row.categoryName(),
                        CatalogText.fold(row.name(), locale).equals(folded)))
                .toList();
    }

    public List<CategoryChoice> categories() {
        return jdbc.query("""
                SELECT c.id, c.name, g.name
                FROM categories c LEFT JOIN category_groups g ON g.id = c.category_group_number
                ORDER BY g.name COLLATE NOCASE, c.name COLLATE NOCASE, c.id
                """, (row, index) -> new CategoryChoice(row.getLong(1), row.getString(2), row.getString(3)));
    }

    public List<ListChoice> listChoices() {
        var choices = new ArrayList<ListChoice>();
        collectListChoices(CustomTopicListService.tree(lists.lists()), "", choices);
        return choices;
    }

    private static void collectListChoices(List<CustomTopicListService.Node> nodes, String parent, List<ListChoice> choices) {
        for (var node : nodes) {
            String name = parent + node.list().name();
            choices.add(new ListChoice(node.list().id(), name));
            collectListChoices(node.children(), name + " / ", choices);
        }
    }

    @Transactional
    public Result add(Long topicId, String name, Long categoryId, Long listId, IdleClock.Claim idle) {
        long credited = idle == null ? 0 : idleClock.claim(idle);
        if (listId != null) lists.require(listId);
        Topic topic = selectTopic(topicId, name, categoryId, listId);
        if (idle == null) return addForDay(topic, 0, LocalDate.now(clock.getZoneId()));
        return creditIdle(topic, idle, credited);
    }

    public record IntervalResult(long entryId, long seconds) {}

    @Transactional
    public IntervalResult addInterval(Long topicId, String name, Long categoryId, LocalDate date, long start, long end) {
        var period = idleClock.claimGap(date, start, end);
        Topic topic = selectTopic(topicId, name, categoryId, null);
        timeCredits.creditIdleDays(topic.getId(), new IdleClock.Claim(start, end), period);
        Entry saved = findEntry(topic.getId(), date);
        if (saved == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Could not locate the entry.");
        return new IntervalResult(saved.getId(), (end - start) / 1000);
    }

    @Transactional
    public Result repeat(long topicId, Long listId, IdleClock.Claim idle) {
        if (idle == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an idle interval.");
        long credited = idleClock.claim(idle);
        if (!idleClock.isLastTarget(topicId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The last idle topic is no longer available.");
        }
        if (listId != null) lists.require(listId);
        return creditIdle(selectTopic(topicId, null, null, listId), idle, credited);
    }

    private Result creditIdle(Topic topic, IdleClock.Claim idle, long credited) {
        var boundary = days.current();
        var lastDate = boundary.date(idle.through() - 1);
        boolean created = findEntry(topic.getId(), lastDate) == null;
        var credits = timeCredits.creditIdleDays(topic.getId(), idle, boundary);
        idleClock.remember(topic.getId());
        return new Result(topic.getId(), created, credited, lastDate,
                credits.stream().map(EntryTimeCredits.Credit::date).toList(), credits);
    }

    @Transactional
    public SplitResult split(IdleClock.Claim idle, Long listId, List<Allocation> allocations) {
        if (idle == null || allocations == null || allocations.size() < 2 || allocations.size() > 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose 2 to 20 topics for this split.");
        }
        long credited = idleClock.claim(idle);
        var boundary = days.current();
        if (boundary.crosses(idle.since(), idle.through())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Idle time spans multiple days. Allocate it to one topic.");
        }
        long remainder = credited;
        for (Allocation part : allocations) {
            if (part == null || part.seconds() < 1 || part.seconds() > remainder) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Split amounts must add up to the captured idle time.");
            }
            remainder -= part.seconds();
        }
        if (remainder != 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Allocate the entire captured idle time.");
        if (listId != null) lists.require(listId);

        var day = boundary.date(idle.since());
        var topicIds = new HashSet<Long>();
        var addedTopics = new ArrayList<Long>();
        var credits = new ArrayList<EntryTimeCredits.Credit>();
        for (Allocation part : allocations) {
            Topic topic = selectTopic(part.topicId(), part.name(), part.categoryId(), listId);
            Result result = addForDay(topic, part.seconds(), day);
            if (!topicIds.add(result.topicId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Choose each topic only once.");
            }
            addedTopics.add(result.topicId());
            credits.addAll(result.credits());
        }
        idleClock.remember(null);
        return new SplitResult(addedTopics.get(0), credited, allocations.size(), List.copyOf(addedTopics), day, List.copyOf(credits));
    }

    Topic selectTopic(Long topicId, String name, Long categoryId, Long listId) {
        Topic topic;
        if (topicId != null) {
            topic = topics.findById(topicId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        } else {
            String title = validName(name);
            if (categoryId == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select a category");
            if (search(title).stream().anyMatch(Match::exact)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Select the existing topic");
            }
            topic = new Topic();
            topic.setName(title);
            topic.setCategory(categories.findById(categoryId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
            topic = topics.saveAndFlush(topic);
        }
        if (listId != null) lists.add(listId, List.of(topic.getId()));

        return topic;
    }

    private Entry findEntry(long topicId, LocalDate date) {
        var zone = clock.getZoneId();
        long start = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        return entries.findByTopicIdAndDateInterval(topicId, start, end - 1).stream().findFirst().orElse(null);
    }

    private Result addForDay(Topic topic, long credited, LocalDate date) {
        Entry entry = findEntry(topic.getId(), date);
        boolean created = entry == null;
        if (created) {
            entry = new Entry();
            entry.setTopic(topic);
            entry.setDateMillisYmd(date.atStartOfDay(clock.getZoneId()).toInstant().toEpochMilli());
            entry.setStatus(0);
        }
        if (credited > 0) {
            try {
                entry.setDurationSeconds(Math.addExact(entry.getDurationSeconds() == null ? 0 : entry.getDurationSeconds(), credited));
                entry.setDurationCount(Math.incrementExact(entry.getDurationCount()));
            } catch (ArithmeticException overflow) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Entry duration would exceed its maximum");
            }
        }
        if (created || credited > 0) entries.saveAndFlush(entry);
        if (created) topicService.updateTopicStatus(topic.getId());
        return new Result(topic.getId(), created, credited, date, List.of(date), List.of(
                new EntryTimeCredits.Credit(entry.getId(), topic.getId(), date, entry.getDurationSeconds(), entry.getDurationCount())));
    }

    private static String validName(String input) {
        String name = input == null ? "" : input.strip();
        if (name.isBlank() || name.length() > 255 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a topic name of 1–255 characters");
        }
        return name;
    }

    public record Match(long id, String name, String category, boolean exact) {}
    public record CategoryChoice(long id, String name, String group) {}
    public record ListChoice(long id, String name) {}
    public record Allocation(Long topicId, String name, Long categoryId, long seconds) {}
    public record SplitResult(long topicId, long creditedSeconds, int allocatedEntries,
                              List<Long> topicIds, LocalDate date, List<EntryTimeCredits.Credit> credits) {}
    public record Result(long topicId, boolean entryCreated, long creditedSeconds, LocalDate date,
                         List<LocalDate> creditDates, List<EntryTimeCredits.Credit> credits) {}
}
