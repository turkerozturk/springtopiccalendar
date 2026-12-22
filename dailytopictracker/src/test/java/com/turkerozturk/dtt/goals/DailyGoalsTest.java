package com.turkerozturk.dtt.goals;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.goals.DailyGoal.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DailyGoalsTest {
    @TempDir Path directory;
    private JdbcTemplate db;
    private DailyGoals goals;
    private final ZoneId zone = ZoneId.of("Europe/Istanbul");
    private final LocalDate day = LocalDate.of(2026, 12, 22);

    @BeforeEach
    void setup() {
        var ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + directory.resolve("goals.db"));
        Flyway.configure().dataSource(ds).target("60").load().migrate();
        db = new JdbcTemplate(ds);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES (1,'Home',0,'#ffffff'),(2,'Work',1,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES (1,'Kitchen',1),(2,'Garden',1),(3,'Desk',2)");
        db.update("INSERT INTO topics(id,name,category_id) VALUES (1,'A',1),(2,'B',1),(3,'C',2),(4,'D',3)");
        db.update("INSERT INTO topic_tags VALUES (1,'temizlik'),(1,'d\u00fczen, ek'),(2,'d\u00fczen, ek'),(3,'temizlik')");
        entry(1, day, 1, 3600, 2);
        entry(2, day, 0, 3600, 3);
        entry(4, day, 1, 100, 1);
        entry(1, day.plusDays(1), 1, 1, 1);
        Flyway.configure().dataSource(ds).load().migrate();
        goals = new DailyGoals(db, new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return zone; }
        }, new ObjectMapper());
    }

    private void entry(int topic, LocalDate date, int status, int time, int count) {
        db.update("INSERT INTO entries(topic_id,date_millis_ymd,status,duration_seconds,duration_count) VALUES (?,?,?,?,?)",
                topic, date.atStartOfDay(zone).toInstant().toEpochMilli(), status, time, count);
    }

    private DailyGoal shared(Rule rule) {
        return new DailyGoal(null, "Housework", Scope.TAGS, null, List.of("temizlik", "d\u00fczen, ek"),
                rule, 5, 120, 6, 7, "\u2b50", null, null);
    }

    private DailyGoal target(Scope scope, Rule rule, Integer done, Integer minutes, Integer count) {
        return new DailyGoal(null, "Goal", scope, 1L, List.of(), rule, done, minutes, count, 3, "", null, null);
    }

    @Test
    void overlappingTagsCountOnceAndAnOrGoalCanBeMetWithTimeAlone() {
        var id = goals.save(shared(Rule.ANY));
        assertEquals(List.of("temizlik", "d\u00fczen, ek"), goals.find(id).tags());
        var report = goals.report(day, day);
        var result = report.goals().get(0);
        assertEquals(List.of(1L, 2L, 3L), result.topicIds());
        assertEquals(List.of("1 / 5", "02:00:00 / 02:00:00", "5 / 6"),
                result.measures().stream().map(Measure::ratio).toList());
        assertEquals(State.MET, result.state());
        assertEquals(7, report.points());
        assertEquals(1, report.earned());
        db.update("UPDATE entries SET duration_seconds=3599 WHERE topic_id=2");
        assertEquals(State.OPEN, goals.report(day, day).goals().get(0).state());
        assertEquals(0, goals.report(day, day).points());
    }

    @Test
    void allMeasuresAndScopesUseTheirOwnMembershipAndSavedDates() {
        goals.save(target(Scope.TOPIC, Rule.ANY, 1, null, null));
        goals.save(target(Scope.CATEGORY, Rule.ALL, 2, 120, null));
        goals.save(target(Scope.GROUP, Rule.ANY, null, null, 5));
        var report = goals.report(day, day);
        assertEquals(List.of(1, 2, 3), report.goals().stream().map(g -> g.topicIds().size()).toList());
        assertEquals(List.of(State.MET, State.OPEN, State.MET), report.goals().stream().map(Progress::state).toList());
        db.update("UPDATE entries SET status=1 WHERE topic_id=2");
        assertEquals(9, goals.report(day, day).points());
        assertEquals(0, goals.report(day.plusDays(1), day).points());
        assertEquals(0, goals.report(day.minusDays(1), day).points());
    }

    @Test
    void limitsAreInclusiveAndAwardedOnlyOnLoggedPastDays() {
        goals.save(target(Scope.GROUP, Rule.LIMIT, 2, 120, null));
        assertEquals(State.AT_LIMIT, goals.report(day, day).goals().get(0).state());
        assertEquals(0, goals.report(day, day).points());
        assertEquals(3, goals.report(day, day.plusDays(1)).points());
        db.update("UPDATE entries SET duration_seconds=3601 WHERE topic_id=2");
        assertEquals(State.OVER, goals.report(day, day.plusDays(1)).goals().get(0).state());
        assertEquals(1, goals.report(day, day).over());
        assertEquals(State.EMPTY, goals.report(day.minusDays(1), day).goals().get(0).state());
        assertEquals(0, goals.report(day.minusDays(1), day).points());
    }

    @Test
    void zeroLimitAndDeletedTargetNeverFollowAReusedId() {
        goals.save(target(Scope.TOPIC, Rule.LIMIT, 0, null, null));
        assertEquals(State.OVER, goals.report(day, day).goals().get(0).state());
        db.update("DELETE FROM entries WHERE topic_id=1");
        db.update("DELETE FROM topics WHERE id=1");
        db.update("INSERT INTO topics(id,name,category_id) VALUES(1,'Replacement',1)");
        assertEquals(State.MISSING, goals.report(day, day.plusDays(1)).goals().get(0).state());
        assertEquals(0, goals.report(day, day.plusDays(1)).points());
    }

    @Test
    void editedDatesAreInclusiveAndDeletingARuleKeepsEntries() {
        long id = goals.save(shared(Rule.ALL));
        goals.save(new DailyGoal(id, "A", Scope.TOPIC, 1L, List.of(), Rule.ANY, 1, null, null, 2, "A", day, day));
        assertEquals(2, goals.report(day, day).points());
        assertEquals(1, goals.report(day.minusDays(1), day).inactive().size());
        assertEquals(0, goals.report(day.plusDays(1), day).goals().size());
        goals.delete(id);
        assertTrue(goals.report(day, day).goals().isEmpty());
        assertThrows(ResponseStatusException.class, () -> goals.find(id));
        assertEquals(4, db.queryForObject("SELECT COUNT(*) FROM entries", Integer.class));
    }

    @Test
    void rejectsInvalidTargetsThresholdsAndDates() {
        assertThrows(ResponseStatusException.class, () -> goals.save(target(Scope.TOPIC, Rule.ANY, null, null, null)));
        assertThrows(ResponseStatusException.class, () -> goals.save(target(Scope.TOPIC, Rule.ALL, null, 0, null)));
        assertThrows(ResponseStatusException.class, () -> goals.save(target(Scope.TOPIC, Rule.LIMIT, -1, null, null)));
        assertThrows(ResponseStatusException.class, () -> goals.save(target(Scope.TAGS, Rule.ANY, 1, null, null)));
        assertThrows(ResponseStatusException.class, () -> goals.save(new DailyGoal(null, "A", Scope.TOPIC, 100L, List.of(),
                Rule.ANY, 1, null, null, 0, "", null, null)));
        assertThrows(ResponseStatusException.class, () -> goals.save(new DailyGoal(null, "A", Scope.TOPIC, 1L, List.of(),
                Rule.ANY, 1, null, null, 0, "", day, day.minusDays(1))));
    }
}
