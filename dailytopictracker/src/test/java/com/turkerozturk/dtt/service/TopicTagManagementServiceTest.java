package com.turkerozturk.dtt.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static com.turkerozturk.dtt.service.TopicTagManagementService.Operation.*;
import static org.junit.jupiter.api.Assertions.*;

class TopicTagManagementServiceTest {
    @TempDir
    Path directory;
    private JdbcTemplate jdbc;
    private TransactionTemplate transactions;
    private TopicTagService tags;
    private TopicTagManagementService manager;

    @BeforeEach
    void createFixture() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("tags.db"));
        jdbc = new JdbcTemplate(source);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        var named = new NamedParameterJdbcTemplate(jdbc);
        tags = new TopicTagService(named, "tr");
        manager = new TopicTagManagementService(named, tags);

        jdbc.execute("CREATE TABLE category_groups(id INTEGER PRIMARY KEY, name TEXT)");
        jdbc.execute("CREATE TABLE categories(id INTEGER PRIMARY KEY, name TEXT, category_group_number INTEGER)");
        jdbc.execute("CREATE TABLE topics(id INTEGER PRIMARY KEY, name TEXT, category_id INTEGER)");
        jdbc.execute("CREATE TABLE topic_tags(topic_id INTEGER, tag TEXT, PRIMARY KEY(topic_id, tag))");
        jdbc.update("INSERT INTO category_groups VALUES (1,'Health'), (2,'Home')");
        jdbc.update("INSERT INTO categories VALUES (10,'Fitness',1), (20,'Cleaning',2), (30,'Recipes',2)");
        jdbc.update("INSERT INTO topics VALUES (1,'İş planı',10), (2,'Cleaning',20), (3,'Dinner',30)");
        tags.addTags(1, List.of("daily task", "old name", "Old name"));
        tags.addTags(2, List.of("old name"));
    }

    @Test
    void previewsAndMergesExactTagsAcrossCategoryAndGroupSelections() {
        var request = manager.request(RENAME, "old name", "daily task", null, List.of(10L, 20L), List.of(2L));
        var preview = manager.preview(request);
        assertEquals(2, preview.affected());
        assertEquals(List.of("Old name", "daily task", "old name"), preview.examples().get(0).before());
        assertEquals(List.of("Old name", "daily task"), preview.examples().get(0).after());
        assertTrue(tags.tagsForTopic(1).contains("old name"));

        int changed = transactions.execute(status -> manager.apply(request, preview.fingerprint()));
        assertEquals(2, changed);
        assertEquals(List.of("daily task"), tags.tagsForTopic(2));
        assertEquals(2, tags.tagsForTopic(1).size());
        assertTrue(tags.tagsForTopic(1).contains("Old name"));
        assertTrue(tags.tagsForTopic(3).isEmpty());
    }

    @Test
    void rejectsStalePreviewsAndSupportsGlobalAddScopedRemoveAndOneTopicReplace() {
        var add = manager.request(ADD, "new label\n\nsecond", "", null, List.of(), List.of());
        var preview = manager.preview(add);
        assertEquals(3, preview.affected());
        tags.addTags(2, List.of("concurrent"));
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                transactions.execute(status -> manager.apply(add, preview.fingerprint()))).getStatusCode());
        assertTrue(tags.tagsForTopic(3).isEmpty());

        apply(add);
        var remove = manager.request(REMOVE, "old name\nnew label", "", null, List.of(), List.of(2L));
        apply(remove);
        assertTrue(tags.tagsForTopic(1).contains("new label"));
        assertEquals(List.of("second"), tags.tagsForTopic(3));
        assertFalse(tags.tagsForTopic(2).contains("old name"));
        apply(manager.request(REPLACE, "", "", 1L, List.of(), List.of()));
        assertTrue(tags.tagsForTopic(1).isEmpty());
        assertFalse(tags.tagsForTopic(2).isEmpty());
    }

    @Test
    void findsTurkishTopicNamesWhileKeepingTagFiltersExact() {
        var result = transactions.execute(status -> manager.browse("is plani", "Old name", 0));
        assertEquals(1, result.total());
        assertEquals("İş planı", result.topics().get(0).topic().name());
        assertEquals(0, manager.browse("", "OLD NAME", 0).total());
    }

    private void apply(TopicTagManagementService.Request request) {
        var preview = manager.preview(request);
        transactions.execute(status -> manager.apply(request, preview.fingerprint()));
    }
}
