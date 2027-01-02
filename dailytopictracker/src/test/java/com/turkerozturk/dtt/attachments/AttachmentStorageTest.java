package com.turkerozturk.dtt.attachments;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class AttachmentStorageTest {
    @TempDir
    Path directory;

    @Test void imageIndexResolvesAllOwnersAndExcludesOtherFiles() throws Exception {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + directory.resolve("images.db"));
        Flyway.configure().dataSource(source).load().migrate();
        var db = new JdbcTemplate(source);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,1000,0)");
        var storage = new AttachmentStorage(db, new AttachmentSettings(null,null) {
            @Override public String directory() { return directory.resolve("photos").toString(); }
            @Override public int limitMiB() { return 1; }
        }, new DataSourceTransactionManager(source));
        var photo = new byte[]{(byte)255,(byte)216,(byte)255,1};
        for (var kind : AttachmentOwner.values()) {
            storage.upload(kind,1,"a.jpg",null,4,new ByteArrayInputStream(photo));
        }
        storage.upload(AttachmentOwner.TOPIC,1,"text.jpg",null,4,new ByteArrayInputStream(new byte[4]));
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES(1,'work'),(1,'workshop')");
        var images = storage.images();
        assertEquals(4,images.size());
        assertEquals(java.util.List.of("Group","Category","Topic","Topic"),
                images.stream().map(AttachmentStorage.ImageRow::title).toList());
        assertEquals(1000L,images.get(3).day());
        assertNull(images.get(2).day());
        assertEquals(java.util.List.of("Category", "work", "workshop"), images.get(3).tags());
        assertEquals(images.get(2).tags(), images.get(3).tags());
        assertTrue(images.get(1).tags().isEmpty());
        assertTrue(images.get(0).tags().isEmpty());
        assertEquals("/entries/edit/1", images.get(3).getOwnerPath());
        assertEquals("/topics/1", images.get(2).getOwnerPath());
        assertEquals(new AttachmentStorage.EntryOwner(1, "Topic", 1000), storage.entryOwner(1));
    }

    @Test
    void storesOnlyMetadataAndQueuesCleanupWhenTheOwnerDeletionCommits() throws Exception {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("attachments-test.db"));
        Flyway.configure().dataSource(dataSource).target("42").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        jdbc.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        jdbc.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Topic',1)");
        jdbc.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (1,1,1000,0)");
        assertEquals(1, Flyway.configure().dataSource(dataSource).target("43").load().migrate().migrationsExecuted);

        Path files = directory.resolve("files");
        var settings = new AttachmentSettings(null, null) {
            @Override public String directory() { return files.toString(); }
            @Override public int limitMiB() { return 1; }
        };
        var manager = new DataSourceTransactionManager(dataSource);
        var storage = new AttachmentStorage(jdbc, settings, manager);
        byte[] contents = "a note".getBytes(StandardCharsets.UTF_8);
        try (var input = new ByteArrayInputStream(contents)) {
            var attachment = storage.upload(AttachmentOwner.ENTRY, 1, "C:\\fakepath\\not.txt", 2000L, -1, input);
            assertEquals("not.txt", attachment.filename());
            assertEquals(2000L, attachment.fileModifiedAt());
            assertEquals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents)), attachment.sha256());
            assertArrayEquals(contents, Files.readAllBytes(attachment.file()));

            var oversized = new ByteArrayInputStream(new byte[1024 * 1024 + 1]);
            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, assertThrows(ResponseStatusException.class,
                    () -> storage.upload(AttachmentOwner.ENTRY, 1, "oversized.bin", null, -1, oversized)).getStatusCode());
            try (var onDisk = Files.list(files)) {
                assertEquals(1, onDisk.count());
            }

            var path = attachment.file();
            new TransactionTemplate(manager).executeWithoutResult(transaction -> {
                jdbc.update("DELETE FROM entries WHERE id = 1");
                transaction.setRollbackOnly();
            });
            storage.cleanDeletedFiles();
            assertTrue(Files.exists(path));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM attachments", Integer.class));

            jdbc.update("DELETE FROM entries WHERE id = 1");
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM attachments", Integer.class));
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM attachment_file_cleanup", Integer.class));
            storage.cleanDeletedFiles();
            assertFalse(Files.exists(path));
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM attachment_file_cleanup", Integer.class));
        }
    }
}
