package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.EntityIcons;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CustomTopicListServiceTest {
    @TempDir
    Path directory;

    @Test
    void upgradesAnExistingDatabaseAndKeepsTopicsWhenListsAreRemoved() throws Exception {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("tracker.db"));
        Flyway.configure().dataSource(dataSource).target("36").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id, name, priority, background_color) VALUES (1, 'Group', 0, '#ffffff')");
        jdbc.update("INSERT INTO categories(id, name, category_group_number) VALUES (1, 'Category', 1)");
        jdbc.update("INSERT INTO topics(id, name, category_id) VALUES (1, 'Topic', 1)");
        Flyway.configure().dataSource(dataSource).load().migrate();

        var service = new CustomTopicListService(jdbc, new NamedParameterJdbcTemplate(jdbc),
                new EntityIcons(directory.resolve("icons").toString()));
        long root = service.create("Root", "heart", null);
        long middle = service.create("Middle", null, root);
        long leaf = service.create("Leaf", null, middle);
        service.add(root, List.of(1L));
        service.add(middle, List.of(1L));
        service.add(middle, List.of(1L));
        assertEquals(1, service.members(middle, 0).getTotalElements());
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(ResponseStatusException.class,
                () -> service.update(root, "Root", null, leaf)).getStatusCode());
        assertEquals(leaf, CustomTopicListService.tree(service.lists()).get(0).children().get(0)
                .children().get(0).list().id());

        service.delete(middle);
        assertEquals(root, service.require(leaf).parentId());
        assertNull(service.require(root).parentId());
        assertEquals(1, service.members(root, 0).getTotalElements());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM topics", Integer.class));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM custom_topic_list_members", Integer.class));

        jdbc.update("DELETE FROM topics WHERE id = 1");
        assertEquals(0, service.members(root, 0).getTotalElements());
    }
}
