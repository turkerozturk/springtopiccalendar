package com.turkerozturk.dtt.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntryAuditMigrationTest {
    @TempDir
    Path directory;

    @Test
    void recordsSnapshotsForExternalWritesAndRetainsDeletedEntries() {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("audit.db"));
        Flyway.configure().dataSource(dataSource).target("41").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id, name, priority, background_color) VALUES (1, 'Group', 0, '#ffffff')");
        jdbc.update("INSERT INTO categories(id, name, category_group_number) VALUES (1, 'Category', 1)");
        jdbc.update("INSERT INTO topics(id, name, category_id) VALUES (1, 'Source', 1), (2, 'Target', 1)");
        jdbc.update("INSERT INTO entries(id, topic_id, date_millis_ymd, status) VALUES (1, 1, 1000, 0)");
        jdbc.update("INSERT INTO notes(entry_id, content) VALUES (1, 'First note')");
        Flyway.configure().dataSource(dataSource).load().migrate();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM entries_audit", Integer.class));

        jdbc.update("UPDATE notes SET content = 'Updated note' WHERE entry_id = 1");
        jdbc.update("UPDATE entries SET topic_id = 2, date_millis_ymd = 2000, status = 2 WHERE id = 1");
        jdbc.update("UPDATE entries SET status = 2 WHERE id = 1");
        new TransactionTemplate(new DataSourceTransactionManager(dataSource)).executeWithoutResult(transaction -> {
            jdbc.update("UPDATE notes SET content = 'Rolled back' WHERE entry_id = 1");
            transaction.setRollbackOnly();
        });
        jdbc.update("DELETE FROM entries WHERE id = 1");
        assertEquals(List.of("UPDATE", "UPDATE", "DELETE"),
                jdbc.queryForList("SELECT operation FROM entries_audit ORDER BY id", String.class));
        var changed = jdbc.queryForMap("SELECT * FROM entries_audit WHERE operation = 'UPDATE' AND subject = 'ENTRY'");
        assertEquals(1, changed.get("before_topic_id"));
        assertEquals(2, changed.get("after_topic_id"));
        assertEquals(1000, changed.get("before_date_ms"));
        assertEquals(2000, changed.get("after_date_ms"));
        assertEquals(0, changed.get("before_status"));
        assertEquals(2, changed.get("after_status"));
        var deleted = jdbc.queryForMap("SELECT * FROM entries_audit WHERE operation = 'DELETE'");
        assertEquals("Updated note", deleted.get("before_note"));
        assertNull(deleted.get("username"));
        assertTrue(((Number) deleted.get("occurred_at_ms")).longValue() > 0);
    }
}
