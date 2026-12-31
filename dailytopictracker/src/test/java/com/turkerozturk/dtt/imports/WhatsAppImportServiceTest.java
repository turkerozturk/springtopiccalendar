package com.turkerozturk.dtt.imports;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.*;
import java.util.List;

import static com.turkerozturk.dtt.imports.WhatsAppImportService.*;
import static com.turkerozturk.dtt.imports.WhatsAppReader.*;
import static com.turkerozturk.dtt.imports.WhatsAppReaderTest.parse;
import static org.junit.jupiter.api.Assertions.*;

class WhatsAppImportServiceTest {
    private JdbcTemplate db;
    private WhatsAppImportService service;
    private final LocalDate date = LocalDate.of(2026,12,31);
    private final List<Target> targets = List.of(new Target(0,1L,""));
    private final Options all = new Options(null,null,targets);

    @BeforeEach void setup(@TempDir Path dir) {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("import.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        var clock = new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return ZoneId.of("Europe/Istanbul"); }
        };
        service = new WhatsAppImportService(db,null,null,null,clock);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Test',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Günlük',1)");
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES(1,'Gezi',1,1)");
    }

    private void existing(String note) {
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status,duration_seconds) VALUES(1,1,?,2,65)",
                date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli());
        db.update("INSERT INTO notes(entry_id,content) VALUES(1,?)",note);
    }

    @Test void inclusiveDayCountsRepeatedMessagesWithoutDroppingNewCopies() throws Exception {
        existing("Not\n2026-12-31 14:00:00\nWhatsApp · Gezi · Ada\n│ Merhaba\n│ devam\n\n"+
                "2026-12-31 14:01:00\nWhatsApp · Ada · A · B\n│ Tamam");
        var batch = parse("30.12.2026 23:59 - Ben: Önce\n"+
                "31.12.2026 14:00 - Ada: Merhaba\ndevam\n".repeat(2)+
                "31.12.2026 14:01 - A · B: Tamam\n1.1.2027 00:00 - Ada: Sonra",Order.DMY);
        var row = service.preview(batch,new Options(date,date,targets)).rows().get(0);
        assertEquals(2,row.duplicates());
        assertEquals(1,row.added());
        assertEquals(1,row.appended());
        assertEquals(0,row.created());
        assertEquals(2,service.preview(batch,all).rows().get(0).created());
        assertEquals(date.toString(),service.choices().get(0).lastChat());
        assertEquals(1,db.queryForObject("SELECT count(*) FROM entries",Integer.class));
    }

    @Test void recognizesAnEmptyMessageAtTheEndOfAMobileNote() throws Exception {
        existing("2026-12-31 14:00:00\nWhatsApp · Gezi · Ada");
        var batch = parse("31.12.2026 14:00 - Ada:",Order.DMY);
        var row = service.preview(batch,all).rows().get(0);
        assertEquals(1,row.duplicates());
        assertEquals(0,row.added());
    }

    @Test void requiresAnotherPreviewIfTheDayWasCreatedWhileReviewing() throws Exception {
        var batch = parse("31.12.2026 10:00 - Ada: Merhaba",Order.DMY);
        String database = db.queryForObject("SELECT database_id FROM mobile_identity",String.class);
        var report = service.preview(batch,all);
        existing("Yeni not");
        assertEquals("changed",assertThrows(Invalid.class,()->service.apply(database,batch,all,report)).getMessage());
        assertEquals("Yeni not",db.queryForObject("SELECT content FROM notes",String.class));
    }

    @Test void skipsWholeOversizedDayAndRejectsInvalidRangeOrDuplicateTopicName() throws Exception {
        existing("a".repeat(65530));
        var batch = parse("31.12.2026 14:00 - Ada: Merhaba\n01.01.2027 09:00 - Ada: Selam",Order.DMY);
        var row = service.preview(batch,all).rows().get(0);
        assertEquals(List.of(date),row.full());
        assertEquals(1,row.added());
        assertEquals("2027-01-01",row.first());
        assertThrows(Invalid.class,()->service.preview(batch,new Options(date,date.minusDays(1),targets)));
        assertThrows(Invalid.class,()->service.preview(batch,new Options(null,null,List.of(new Target(0,null,"Gezi")))));
    }
}
