package com.turkerozturk.dtt.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class TrackerNeutralDateMigrationTest {
    @TempDir
    Path directory;

    @Test
    void backfillsTheEarliestNeutralWithoutChangingTheFutureNeutralUsedByReports() {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("tracker.db"));
        Flyway.configure().dataSource(dataSource).target("38").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id, name, priority, background_color) VALUES (1, 'Group', 0, '#ffffff')");
        jdbc.update("INSERT INTO categories(id, name, category_group_number) VALUES (1, 'Category', 1)");
        jdbc.update("""
                INSERT INTO topics(id, name, category_id, first_future_neutral_entry_date_millis_ymd)
                VALUES (1, 'With neutral entries', 1, 4000), (2, 'Without neutral entries', 1, NULL)
                """);
        jdbc.update("""
                INSERT INTO entries(topic_id, date_millis_ymd, status)
                VALUES (1, 1000, 1), (1, 2000, 0), (1, 4000, 0), (2, 2000, 2)
                """);

        Flyway.configure().dataSource(dataSource).load().migrate();
        assertEquals(2000L, jdbc.queryForObject(
                "SELECT first_neutral_entry_date_millis_ymd FROM topics WHERE id = 1", Long.class));
        assertEquals(4000L, jdbc.queryForObject(
                "SELECT first_future_neutral_entry_date_millis_ymd FROM topics WHERE id = 1", Long.class));
        assertNull(jdbc.queryForObject("SELECT first_neutral_entry_date_millis_ymd FROM topics WHERE id = 2", Long.class));
    }
}
