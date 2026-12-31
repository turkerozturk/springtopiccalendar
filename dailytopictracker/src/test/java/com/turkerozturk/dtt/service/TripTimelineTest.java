package com.turkerozturk.dtt.service;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TripTimelineTest {
    private final ZoneId zone = ZoneId.of("Europe/Istanbul");
    private final LocalDate day = LocalDate.of(2026,12,31);
    private TripTimeline timeline;
    private JdbcTemplate db;

    @BeforeEach void setup(@TempDir Path dir) {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("trips.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        timeline = new TripTimeline(new NamedParameterJdbcTemplate(db));
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Test',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Günlük',1)");
    }

    private void topic(int id,String name) {
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES(?,?,1,1)",id,name);
        entry(id,id,day);
    }

    private void entry(int id,int topic,LocalDate date) {
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES(?,?,?,1)",
                id,topic,date.atStartOfDay(zone).toInstant().toEpochMilli());
    }

    @Test void interleavesStopsWithoutMovingFilesOrDroppingPlainEntries() {
        topic(1,"Gezi");
        topic(2,"İletişim");
        topic(3,"Bilet");
        entry(4,1,day.minusDays(1));
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES (1,'A'),(1,'B'),(2,'B')");
        db.update("INSERT INTO notes(entry_id,content) VALUES(1,?),(2,?)",
                "2026-12-31 10:00:00\nPark\n2026-12-31 12:00:00\nİskele",
                "2026-12-31 11:30:00\ngpscoordinates: 2026-31-12 11:30:00 41 29\nSMS");
        db.update("""
                INSERT INTO attachments(owner_kind,owner_id,filename,storage_directory,storage_key,
                    size_bytes,mime_type,sha256,uploaded_at_ms) VALUES
                    ('entry',1,'dtt-20261231-120000--park.jpg','d','a',10,'image/jpeg',?,1),
                    ('entry',2,'dtt-20261231-120000--other.jpg','d','b',10,'image/jpeg',?,1)
                ""","a".repeat(64),"b".repeat(64));
        var page = timeline.read(null,null,day,day,List.of(),0,zone);
        assertEquals(3,page.entries());
        assertEquals(1,page.points());
        assertEquals(2,page.files());
        assertEquals(List.of(1L,2L,1L,2L,3L),page.cards().stream().map(c -> c.source().id()).toList());
        assertEquals("park.jpg",page.cards().get(2).stop().files().get(0).name());
        assertTrue(page.cards().get(3).other());
        assertEquals(2,timeline.read(null,null,day,day,List.of("A","B"),0,zone).entries());
        assertEquals(2,timeline.read(null,1L,day.minusDays(1),day,List.of("A"),0,zone).entries());
        assertEquals(1,timeline.read(1L,null,null,null,List.of(),0,zone).entries());
        assertEquals(day,timeline.latest(zone));
    }

    @Test void searchAndHistoryArePagedIndependently() {
        topic(1,"Dışarıda");
        for (int i=2;i<=31;i++) topic(i,"Topic "+i);
        for (int i=1;i<=14;i++) entry(i+100,1,day.minusDays(i));
        var page = timeline.search("",0,zone);
        assertTrue(page.more());
        assertEquals(30,page.topics().size());
        assertEquals(1,timeline.search("",1,zone).topics().size());
        assertEquals(1,timeline.search("gunluk disarida #1",0,zone).topics().size());
        var history = timeline.read(null,1L,null,null,List.of(),0,zone);
        assertTrue(history.more());
        assertEquals(day.minusDays(14).toString(),history.first());
        assertEquals(day.minusDays(1).toString(),history.last());
        var end = timeline.read(null,1L,null,null,List.of(),1,zone);
        assertEquals(day.toString(),end.first());
        assertFalse(end.more());
    }
}
