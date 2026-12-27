package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.ContextTopic;
import com.turkerozturk.dtt.service.EntryContexts.Changes;
import com.turkerozturk.dtt.service.EntryContexts.Link;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class EntryContextsTest {
    @TempDir Path dir;
    private JdbcTemplate db;
    private EntryContexts contexts;
    private TransactionTemplate tx;
    private Long profile;

    @BeforeEach void setup() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("contexts.db"));
        Flyway.configure().dataSource(source).target("64").load().migrate();
        db = new JdbcTemplate(source);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'G',0,'#ffffff')");
        db.update("""
                INSERT INTO categories(id,name,category_group_number,is_archived)
                VALUES(1,'Sports',1,0),(2,'Places',1,0),(3,'Friends',1,0),(4,'Old',1,1)
                """);
        db.update("INSERT INTO topics(id,name,category_id) VALUES(1,'Walk',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(10,1,0,1),(11,1,86400000,0)");
        db.update("INSERT INTO notes(entry_id,content) VALUES(10,'An existing note')");
        Flyway.configure().dataSource(source).load().migrate();
        topic(2, "Park", 2, "#place\r\nlatitude: 41,2\r\nlongitude = -4.31\r\n\r\nlatitude: 72");
        topic(3, "A", 3, "#CONTACT \nprivate");
        topic(4, "Park", 2, "#place");
        topic(5, "B", 3, "#contact");
        topic(6, "Milk", 1, "#food");
        topic(7, "Later", 2, "My note\n#place");
        topic(8, "Prefix", 3, "#contacts");
        topic(9, "Archived", 4, "#place");
        var profiles = new CategoryProfileService(null, null, null) {
            @Override public Optional<Long> getActiveProfileId() { return Optional.ofNullable(profile); }
        };
        var zone = new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return ZoneId.of("Europe/Istanbul"); }
        };
        contexts = new EntryContexts(new NamedParameterJdbcTemplate(db), profiles, zone);
        tx = new TransactionTemplate(new DataSourceTransactionManager(source));
    }

    private void topic(int id, String name, int category, String text) {
        db.update("INSERT INTO topics(id,name,category_id,description) VALUES(?,?,?,?)", id, name, category, text);
    }

    private void save(Changes changes) {
        tx.executeWithoutResult(s -> contexts.apply(10, changes));
    }

    @Test void exactMarkersAndProfileRestrictSearchAndWritesButKeepPreviouslySelectedTopics() {
        assertEquals(List.of(3L,5L,2L,4L), contexts.choices().stream().map(Link::id).toList());
        assertTrue(contexts.choices().stream().allMatch(row -> row.mapsUrl() == null));
        save(new Changes(List.of(2L), null, null));
        profile = 1L;
        db.update("INSERT INTO category_profiles(id,name) VALUES(1,'Work')");
        db.update("INSERT INTO category_profile_categories(profile_id,category_id) VALUES(1,3)");
        assertEquals(List.of(3L,5L), contexts.choices().stream().map(Link::id).toList());
        assertThrows(ResponseStatusException.class, () -> save(new Changes(List.of(4L), null, null)));
        assertEquals(1, contexts.forEntry(10L).size());
        assertTrue(contexts.history(2, 0).items().isEmpty());
    }

    @Test void manyPlacesAndPeopleDoNotGenerateEventsOrExtraEntries() {
        var changes = new Changes(List.of(2L, 4L, 2L), List.of(3L, 5L), null);
        save(changes);
        save(changes);
        save(null);
        assertEquals(4, contexts.forEntry(10L).size());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM entries", Integer.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entry_events", Integer.class));
        assertEquals("An existing note", db.queryForObject("SELECT content FROM notes WHERE entry_id=10", String.class));
        assertEquals("https://www.google.com/maps/search/?api=1&query=41.2%2C-4.31", contexts.forEntry(10L).get(0).mapsUrl());
        assertEquals(LocalDate.of(1970,1,1), contexts.history(2, 0).items().get(0).date());
        save(new Changes(null, null, List.of(4L,3L)));
        assertEquals(List.of(2L,5L), contexts.forEntry(10L).stream().map(Link::id).toList());
        assertTrue(contexts.history(4, 0).items().isEmpty());
    }

    @Test void invalidAdditionsRollBackNoteAndContextAndCannotCrossRoles() {
        save(new Changes(null, List.of(3L), null));
        for (long invalid : List.of(3L, 6L, 7L, 9L, 999L)) {
            assertThrows(ResponseStatusException.class, () -> tx.executeWithoutResult(s -> {
                db.update("UPDATE notes SET content='not committed' WHERE entry_id=10");
                contexts.apply(10, new Changes(List.of(2L,invalid), null, List.of(5L)));
            }));
        }
        assertThrows(ResponseStatusException.class, () -> new Changes(List.of(2L), List.of(2L), null));
        assertThrows(ResponseStatusException.class, () -> new Changes(null, List.of(-1L), null));
        assertEquals(1, contexts.forEntry(10L).size());
        assertEquals("An existing note", db.queryForObject("SELECT content FROM notes WHERE entry_id=10", String.class));
    }

    @Test void markerRemovalAndRenamingDoNotDestroyHistoryAndBothDeletesCleanUp() {
        save(new Changes(List.of(2L), List.of(3L), null));
        db.update("UPDATE topics SET name='Renamed', description='No marker' WHERE id=2");
        Link saved = contexts.forEntry(10L).get(0);
        assertEquals("Renamed", saved.name());
        assertEquals("place", saved.kind());
        assertNull(saved.mapsUrl());
        assertEquals(1, contexts.history(2,0).items().size());
        db.update("DELETE FROM topics WHERE id=2");
        assertEquals(1, contexts.forEntry(10L).size());
        db.update("DELETE FROM entries WHERE id=10");
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entry_context_topics", Integer.class));
    }

    @Test void historyHasStablePagingAcrossMultipleDays() {
        for (int i=1; i<=17; i++) {
            db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(?,1,?,1)", 20+i, 86400000L*(i+1));
            db.update("INSERT INTO entry_context_topics(entry_id,topic_id,kind) VALUES(?,2,'place')", 20+i);
        }
        var first = contexts.history(2,0);
        assertTrue(first.more());
        assertEquals(37, first.items().get(0).entryId());
        assertEquals(15, first.items().size());
        var last = contexts.history(2,1);
        assertFalse(last.more());
        assertEquals(2, last.items().size());
        assertEquals(21, last.items().get(1).entryId());
    }

    @Test void coordinatesAreOptionalAndOnlyValidatedPairsCanCreateMapLinks() {
        for (var description : List.of("#place", "#contact\nlatitude: 1\nlongitude: 2",
                "#place\nlatitude: 91\nlongitude: 0", "#place\nlatitude=0\nlongitude=-181",
                "#place\nlatitude 1\n\nlongitude 2", "#place\nlatitude: 1\nlatitude: 2\nlongitude: 3",
                "#place\nlatitude: NaN\nlongitude: 0", "#place\nlatitude: 0\nlongitude=2&query=other")) {
            assertNull(ContextTopic.mapsUrl(description));
        }
        assertTrue(ContextTopic.mapsUrl("#Place\nLATITUDE -90\nlongitude +180").endsWith("-90%2C180"));
    }
}
