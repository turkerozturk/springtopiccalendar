package com.turkerozturk.dtt.schedule;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TopicScheduleServiceTest {
    @TempDir Path directory;

    @Test
    void usesFiveFieldCronAndMatchesEitherRestrictedDayField() {
        var zone = ZoneId.of("Europe/Istanbul");
        var days = LocalDate.of(2026, 1, 10).datesUntil(LocalDate.of(2026, 1, 24)).toList();
        var cron = CronSchedule.parse(" 0 0 15 jan mon ");
        assertEquals("0 0 15 JAN MON", cron.expression());
        assertEquals(List.of(LocalDate.of(2026, 1, 12), LocalDate.of(2026, 1, 15), LocalDate.of(2026, 1, 19)),
                cron.matchingDays(days, zone));
        assertEquals(List.of(LocalDate.of(2026, 1, 11), LocalDate.of(2026, 1, 18)),
                CronSchedule.parse("0 0 * * 7").matchingDays(days, zone));
        assertEquals(days, CronSchedule.parse("*/10 * * * *").matchingDays(days, zone));
        assertThrows(IllegalArgumentException.class, () -> CronSchedule.parse("0 0 9 * * *"));
        assertThrows(IllegalArgumentException.class, () -> CronSchedule.parse("60 9 * * *"));
    }

    @Test
    void doesNotMarkAClockTimeSkippedByADaylightSavingTransition() {
        var zone = ZoneId.of("Europe/Berlin");
        var days = LocalDate.of(2026, 3, 28).datesUntil(LocalDate.of(2026, 3, 31)).toList();
        assertEquals(List.of(days.get(0), days.get(2)), CronSchedule.parse("30 2 * * *").matchingDays(days, zone));
    }

    @Test
    void storesMultipleRulesAndMatchesEnabledRulesOnlyForTheRequestedTopics() {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + directory.resolve("cron.db"));
        Flyway.configure().dataSource(dataSource).target("50").load().migrate();
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Group',0,'#ffffff')");
        jdbc.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Category',1)");
        jdbc.update("INSERT INTO topics(id,name,category_id) VALUES (11,'Task',1), (12,'Other task',1)");
        Flyway.configure().dataSource(dataSource).load().migrate();

        var zone = new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return ZoneId.of("Europe/Istanbul"); }
        };
        var service = new TopicScheduleService(new NamedParameterJdbcTemplate(jdbc), zone);
        assertTrue(service.save(11, 0, "Morning", "0 9 * * MON", true));
        assertTrue(service.save(11, 0, "Evening", "0 18 * * MON", true));
        assertTrue(service.save(11, 0, "Paused", "0 18 * * *", false));
        assertTrue(service.save(12, 0, "Other topic", "0 0 * * *", true));
        var monday = LocalDate.of(2026, 12, 7);
        assertEquals(Map.of(11L, Map.of(monday, "Evening, Morning")),
                service.matchingDays(List.of(11L), List.of(monday, monday.plusDays(1))));

        var id = service.forTopic(11).get(0).id();
        assertFalse(service.delete(12, id));
        assertFalse(service.save(12, id, "Wrong topic", "0 0 * * *", true));
        assertTrue(service.save(11, id, "Evening postponed", "0 18 * * TUE", true));
        assertEquals(Map.of(11L, Map.of(monday, "Morning", monday.plusDays(1), "Evening postponed")),
                service.matchingDays(List.of(11L), List.of(monday, monday.plusDays(1))));
        jdbc.update("DELETE FROM topics WHERE id = 11");
        assertTrue(service.forTopic(11).isEmpty());
        assertEquals(1, service.forTopic(12).size());
    }
}
