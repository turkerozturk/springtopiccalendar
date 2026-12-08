package com.turkerozturk.dtt.followup;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.EntryEventService;
import com.turkerozturk.dtt.service.TopicService;
import org.flywaydb.core.Flyway;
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

class EntryFollowupsTest {
    @TempDir Path directory;

    @Test
    void confirmsCurrentPlanOnceAndKeepsLinkedTargetWhenSourceIsDeleted() {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("followups.db"));
        Flyway.configure().dataSource(dataSource).target("52").load().migrate();
        var db = new JdbcTemplate(dataSource);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'Source',1),(2,'Target',1)");
        LocalDate first = LocalDate.of(2026, 12, 1);
        var zone = ZoneId.of("Europe/Istanbul");
        long start = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long tomorrow = first.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (11,1,?,1),(12,2,?,2)", start, tomorrow);
        Flyway.configure().dataSource(dataSource).load().migrate();
        db.update("INSERT INTO topic_followup_rules(id,source_topic_id,target_topic_id,offset_days) VALUES (1,1,2,1)");

        var clock = new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return zone; }
        };
        var events = new EntryEventService(new NamedParameterJdbcTemplate(db), clock);
        var followups = new EntryFollowups(db, null, null, new TopicService(), events, clock);
        var transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        var manual = List.of(new EntryFollowups.Destination(2L, null, first.plusDays(1)));
        var input = new EntryFollowups.Selection(List.of(1L), manual, null);
        var preview = followups.preview(11, input);
        assertTrue(preview.ready());
        assertEquals(1, preview.rows().size());
        assertEquals(EntryFollowups.Action.LINK, preview.rows().get(0).action());
        assertFalse(followups.hasLinks(11));

        db.update("UPDATE topic_followup_rules SET offset_days = 2 WHERE id = 1");
        var stale = new EntryFollowups.Selection(input.rules(), manual, preview.revision());
        assertThrows(ResponseStatusException.class, () -> transaction.execute(status -> followups.apply(11, stale)));
        assertFalse(followups.hasLinks(11));
        db.update("UPDATE topic_followup_rules SET offset_days = 1 WHERE id = 1");
        var fresh = followups.preview(11, input);
        var applied = transaction.execute(status -> followups.apply(11,
                new EntryFollowups.Selection(input.rules(), manual, fresh.revision())));
        assertEquals(1, applied.linked());
        assertEquals(EntryFollowups.Action.EXISTING, followups.preview(11, input).rows().get(0).action());
        assertEquals(11L, events.relatedToEntry(12).get(0).followupSource());
        assertNotNull(followups.moveProblem(11, first.plusDays(2), null));
        assertNotNull(followups.moveProblem(12, first.minusDays(1), null));
        assertNull(followups.moveProblem(12, first, null));

        var invalid = followups.preview(11, new EntryFollowups.Selection(List.of(),
                List.of(new EntryFollowups.Destination(2L, null, first.minusDays(1))), null));
        assertFalse(invalid.ready());
        assertEquals("The target date is before the source entry.", invalid.rows().get(0).problem());

        db.update("DELETE FROM entries WHERE id = 11");
        assertEquals(2, db.queryForObject("SELECT status FROM entries WHERE id = 12", Integer.class));
        assertFalse(followups.hasLinks(12));
        assertTrue(events.relatedToEntry(12).isEmpty());
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (13,1,?,0)", start);
        transaction.executeWithoutResult(status -> events.applyManualLinks(13, first, List.of(12L), List.of()));
        assertNull(events.relatedToEntry(12).get(0).followupSource());
    }
}
