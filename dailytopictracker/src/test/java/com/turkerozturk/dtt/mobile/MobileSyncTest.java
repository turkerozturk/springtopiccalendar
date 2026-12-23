package com.turkerozturk.dtt.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.attachments.AttachmentSettings;
import com.turkerozturk.dtt.attachments.AttachmentStorage;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.mobile.MobileSync.Change;
import com.turkerozturk.dtt.mobile.MobileSync.Kind;
import com.turkerozturk.dtt.mobile.MobileSync.Reply;
import com.turkerozturk.dtt.service.TopicService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MobileSyncTest {
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final LocalDate DAY = LocalDate.of(2022, 1, 2);
    private static final long START = DAY.atStartOfDay(ZONE).toInstant().toEpochMilli();

    @TempDir Path dir;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private MobileSync service;
    private String id;

    @BeforeEach void setup() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("sync.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        tx = new TransactionTemplate(manager);
        var storage = new AttachmentStorage(db, new AttachmentSettings(null, null) {
            @Override public String directory() { return dir.resolve("attachments").toString(); }
            @Override public int limitMiB() { return 1; }
        }, manager);
        service = new MobileSync(db, new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return ZONE; }
        }, new TopicService() {
            @Override public void updateTopicStatus(Long topic) { assertEquals(1L, topic); }
        }, null, null, storage, new ObjectMapper().findAndRegisterModules());
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1)");
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES (1,'Walk',1,3)");
        id = service.identity();
    }

    private Reply submit(Change c, byte[] file) {
        return tx.execute(status -> {
            try { return service.apply(id, c, file); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        });
    }

    private Change add(String revision, long start) {
        return new Change(UUID.randomUUID().toString(), 1, DAY, revision, Kind.ADD, null, null, 90L, start, null);
    }

    @Test void preservesOriginalDateAndDoesNotRepeatAPreviouslyCommittedCredit() {
        var c = add("new", START + 4000);
        var result = submit(c, null);
        assertEquals(result, submit(c, null));
        assertTrue(service.day(DAY.plusDays(2)).isEmpty());
        assertEquals(90, service.day(DAY).get(0).seconds());
        assertEquals(1, service.day(DAY).get(0).count());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM entry_time_intervals", Integer.class));
        db.update("UPDATE entries SET status=1");
        var replay = submit(c, null);
        assertTrue(replay.applied());
        assertEquals(result.revision(), replay.revision());
        assertNotEquals(result.revision(), replay.current().revision());
        var stale = submit(add(result.revision(), START), null);
        assertFalse(stale.applied());
        assertEquals(90, stale.current().seconds());
        assertEquals(1, stale.current().status());
    }

    @Test void databaseMismatchBadDateAndReusedIdCannotWrite() {
        assertEquals(HttpStatus.PRECONDITION_FAILED,
                assertThrows(ResponseStatusException.class, () -> service.apply("another", add("new", START), null)).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> submit(add("new", START - 1), null));
        assertTrue(service.day(DAY).isEmpty());
        var c = add("new", START);
        submit(c, null);
        var changed = new Change(c.operation(), 1, DAY, "new", Kind.SET, 1, "overwrite", null, null, null);
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> submit(changed, null)).getStatusCode());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM mobile_receipts", Integer.class));
    }

    @Test void filesShareTheReceiptTransactionAndChangeTheDeletionRevision() throws IOException {
        var create = new Change(UUID.randomUUID().toString(), 1, DAY, "new", Kind.SET, 1, "Yürüyüş", null, null, null);
        var saved = submit(create, null);
        assertEquals(3, db.queryForObject("SELECT weight_snapshot FROM entries", Integer.class));
        var file = new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.FILE,
                null, null, null, null, "not.txt");
        byte[] bytes = {65, 66, 67};
        tx.executeWithoutResult(status -> { submit(file, bytes); status.setRollbackOnly(); });
        try (var children = Files.list(dir.resolve("attachments"))) { assertEquals(0, children.count()); }
        var receipt = submit(file, bytes);
        assertEquals(receipt, submit(file, bytes));
        assertEquals(1, receipt.current().attachments());
        var staleDelete = new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.DELETE,
                null, null, null, null, null);
        assertFalse(submit(staleDelete, null).applied());
        assertEquals("Yürüyüş", service.day(DAY).get(0).note());
    }
}
