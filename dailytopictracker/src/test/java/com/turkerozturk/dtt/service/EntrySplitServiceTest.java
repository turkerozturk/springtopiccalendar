package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.EntrySplitService.*;
import com.turkerozturk.dtt.service.EntryTimeCredits.Interval;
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

import static org.junit.jupiter.api.Assertions.*;

class EntrySplitServiceTest {
    @TempDir Path directory;
    private EntrySplitService service;
    private EntryTimeCredits credits;
    private TransactionTemplate tx;
    private JdbcTemplate db;
    private final LocalDate day = LocalDate.of(2025, 10, 26);
    private final ZoneId zone = ZoneId.of("Europe/Berlin");
    private final long midnight = day.atStartOfDay(zone).toInstant().toEpochMilli();
    private final long start = midnight + 3600123;

    @BeforeEach
    void setup() {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("split.db"));
        Flyway.configure().dataSource(ds).load().migrate();
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        var named = new NamedParameterJdbcTemplate(db);
        var clock = new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return zone; }
        };
        var catalog = new TrackerQuickAddService(null, null, null, null, null, null, clock,
                db, null, null, null, "tr") {
            @Override Topic selectTopic(Long id, String name, Long category, Long list) {
                var topic = new Topic();
                topic.setId(id);
                topic.setName("Topic " + id);
                return topic;
            }
        };
        var topics = new TopicService() {
            @Override public void updateTopicStatus(Long id) {}
        };
        credits = new EntryTimeCredits(db, null, null);
        service = new EntrySplitService(db, clock, catalog, credits, new EntryTimeMove(null, null, db),
                topics, new TopicTagService(named, "tr"), new EntryEventService(named, clock));
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Home',0,'#fff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'House',1),(2,'Other',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Housework',1),(2,'S\u00fcp\u00fcr',2),(3,'Sil',1),(4,'Other',2)");
        db.update("INSERT INTO topic_tags VALUES(1,'temizlik'),(1,'ev'),(2,'temizlik'),(2,'ev')");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds,duration_count) VALUES (1,1,?,1,90,2),(2,2,?,2,7,4)",
                midnight, midnight + 24 * 3600000L);
        db.update("INSERT INTO notes(entry_id,content) VALUES(1,'General'),(2,'Keep me')");
        credits.storeIntervals(1, List.of(span(0, 20000), span(20000, 60000), span(90000, 120321)));
    }

    private Interval span(long a, long b) { return new Interval(start + a, start + b); }

    private Result split(Basis basis, int window, long skip, Part... parts) {
        return tx.execute(status -> service.split(1, new Request(basis, window, skip, List.of(parts), true, false)));
    }

    private Part part(long id, long seconds) { return new Part(id, null, null, seconds); }

    @Test
    void partialTransferKeepsTheSourceAndNotesAndSkipsBreaks() {
        var basis = service.source(1).basis();
        var result = split(basis, -1, 10, part(2, 55), part(3, 0), part(4, 10));
        assertEquals(25, result.durationSeconds());
        assertEquals(2, result.durationCount());
        assertEquals(List.of(span(0, 10000), span(105000, 120321)), service.source(1).basis().intervals());
        assertEquals(List.of(span(10000, 20000), span(20000, 60000), span(90000, 95000)), service.source(2).basis().intervals());
        assertEquals(new EntryTimeCredits.Totals(62L, 5), credits.totals(2));
        assertEquals(new EntryTimeCredits.Totals(null, 0), credits.totals(3));
        assertEquals(new EntryTimeCredits.Totals(10L, 1), credits.totals(4));
        assertEquals(List.of(1, 2, 0, 0), db.queryForList("SELECT status FROM entries ORDER BY id", Integer.class));
        assertEquals(List.of("General", "Keep me"), db.queryForList("SELECT content FROM notes ORDER BY entry_id", String.class));
        assertEquals(3, result.relations().size());
        assertEquals(90, new TimeCoverage(db).recordedSeconds(List.of(1L,2L,3L,4L)).orElseThrow());
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 10, part(2, 5)));
    }

    @Test
    void selectedRunAndLastFractionMoveExactlyWithoutDeletingGeneralEntry() {
        split(service.source(1).basis(), 2, 0, part(3, 30));
        assertEquals(List.of(span(90000, 120321)), service.source(3).basis().intervals());
        split(service.source(1).basis(), -1, 0, part(3, 60));
        assertEquals(0, credits.totals(1).durationSeconds());
        assertTrue(service.source(1).basis().intervals().isEmpty());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM entry_events", Integer.class));
    }

    @Test
    void manualAndUntimedEntriesNeverInventIntervalsOrIncrementAnUntimedCount() {
        db.update("DELETE FROM entry_time_intervals");
        split(service.source(1).basis(), -1, 0, part(2, 40), part(3, 0));
        assertEquals(50, credits.totals(1).durationSeconds());
        assertEquals(47, credits.totals(2).durationSeconds());
        db.update("UPDATE entries SET duration_seconds=NULL WHERE id=1");
        split(service.source(1).basis(), -1, 0, part(4, 0));
        assertNull(credits.totals(1).durationSeconds());
        assertEquals(new EntryTimeCredits.Totals(null, 0), credits.totals(4));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entry_time_intervals", Integer.class));
    }

    @Test
    void overdrawSelfDuplicateOrActiveTargetRollBackTheWholeBatch() {
        var basis = service.source(1).basis();
        assertThrows(ResponseStatusException.class, () -> split(basis, 2, 5, part(3, 26)));
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 0, part(3, 2), part(1, 0)));
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 0, part(3, 1), part(3, 2)));
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 0, part(2, -1)));
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 0, part(2, Long.MAX_VALUE)));
        db.update("INSERT INTO entry_stopwatches(run_id,entry_id,topic_id,started_at,credited_at) VALUES('x',2,2,1,1)");
        assertThrows(ResponseStatusException.class, () -> split(basis, -1, 0, part(3, 10), part(2, 5)));
        assertEquals(basis, service.source(1).basis());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM entries", Integer.class));
    }

    @Test
    void suggestionsPreferSharedTagsAcrossCategoriesAndFindTurkishNames() {
        var choices = service.search(1, "", 0).choices();
        assertEquals(2L, choices.get(0).id());
        assertEquals(2, choices.get(0).common().size());
        assertTrue(choices.get(0).existing());
        assertTrue(choices.stream().noneMatch(c -> c.id() == 1));
        assertEquals(2L, service.search(1, "supur", 0).choices().get(0).id());
    }
}
