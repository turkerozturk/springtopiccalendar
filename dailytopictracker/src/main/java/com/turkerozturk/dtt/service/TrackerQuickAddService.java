package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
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

    public TrackerQuickAddService(TopicListService catalog, TopicRepository topics, CategoryRepository categories,
                                  EntryRepository entries, TopicService topicService, CustomTopicListService lists,
                                  AppTimeZoneProvider clock, JdbcTemplate jdbc, @Value("${app.locale:en}") String language) {
        this.catalog = catalog;
        this.topics = topics;
        this.categories = categories;
        this.entries = entries;
        this.topicService = topicService;
        this.lists = lists;
        this.clock = clock;
        this.jdbc = jdbc;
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

    @Transactional
    public Result add(Long topicId, String name, Long categoryId, Long listId) {
        if (listId != null) lists.require(listId);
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

        var zone = clock.getZoneId();
        LocalDate today = LocalDate.now(zone);
        long start = today.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        boolean created = !entries.existsByTopicIdAndDateMillisYmdBetween(topic.getId(), start, end - 1);
        if (created) {
            Entry entry = new Entry();
            entry.setTopic(topic);
            entry.setDateMillisYmd(start);
            entry.setStatus(0);
            entries.saveAndFlush(entry);
            topicService.updateTopicStatus(topic.getId());
        }
        return new Result(topic.getId(), created);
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
    public record Result(long topicId, boolean entryCreated) {}
}
