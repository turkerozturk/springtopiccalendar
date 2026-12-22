package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.game.DailyGameService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EntryWeightSnapshotTest {
    @Test
    void migrationAndFirstDoneKeepScoresStableWithoutExtraAuditEvents(@TempDir Path directory) {
        var db = new SQLiteDataSource();
        db.setUrl("jdbc:sqlite:" + directory.resolve("weight.db"));
        Flyway.configure().dataSource(db).target("58").load().migrate();
        var sql = new JdbcTemplate(db);
        sql.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Test',0,'#ffffff')");
        sql.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1)");
        sql.update("INSERT INTO topics(id,name,category_id,weight) VALUES(1,'Charge',1,2),(2,'Sweep',1,3),(3,'Rest',1,-1)");
        sql.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(1,1,1,1),(2,2,2,0)");
        Flyway.configure().dataSource(db).load().migrate();
        assertEquals(2, sql.queryForObject("SELECT count(*) FROM entries_audit", Integer.class));
        assertNull(sql.queryForObject("SELECT weight_snapshot FROM entries WHERE id=2", Integer.class));

        sql.update("UPDATE topics SET weight=6 WHERE id=2");
        sql.update("UPDATE entries SET status=1 WHERE id=2");
        sql.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(3,3,3,1)");
        sql.update("UPDATE topics SET weight=10");
        sql.update("UPDATE entries SET status=2 WHERE id=2");
        sql.update("UPDATE entries SET status=1 WHERE id=2");
        sql.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,weight_snapshot) VALUES(4,1,86400000,1,4)");
        assertEquals(List.of(2, 6, -1, 4), sql.queryForList("SELECT weight_snapshot FROM entries ORDER BY id", Integer.class));
        assertEquals(7, sql.queryForObject("SELECT count(*) FROM entries_audit", Integer.class));

        // Closing the day avoids the suggestion query. Day scoring includes all categories.
        var day = LocalDate.ofEpochDay(0);
        sql.update("INSERT INTO game_days(day,closed) VALUES('1970-01-01',1)");
        var zone = new AppTimeZoneProvider();
        var previous = AppTimeZoneProvider.getZone();
        try {
            zone.setZoneId("UTC");
            var game = new DailyGameService(new NamedParameterJdbcTemplate(db), null, null, null, null, null);
            assertEquals(10, game.board(day).score().points());
        } finally {
            if (previous != null) zone.setZoneId(previous.getId());
        }
    }
}
