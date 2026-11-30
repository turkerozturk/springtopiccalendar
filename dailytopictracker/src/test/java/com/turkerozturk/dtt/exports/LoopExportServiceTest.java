package com.turkerozturk.dtt.exports;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.imports.LoopBackupReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoopExportServiceTest {
    @TempDir
    Path directory;

    @Test
    void exportsSelectedTopicsWithLocalDatesNotesAndStableLoopIdentities() throws Exception {
        var source = database(directory.resolve("source.db"));
        source.execute("CREATE TABLE categories (id INTEGER, name TEXT)");
        source.execute("CREATE TABLE topics (id INTEGER, name TEXT, category_id INTEGER, description TEXT)");
        source.execute("CREATE TABLE entries (id INTEGER, topic_id INTEGER, date_millis_ymd INTEGER, status INTEGER)");
        source.execute("CREATE TABLE notes (entry_id INTEGER, content TEXT)");
        source.execute("CREATE TABLE loop_habit_links (source_key TEXT PRIMARY KEY, topic_id INTEGER)");
        source.update("INSERT INTO categories VALUES (1, 'Sample')");
        source.update("INSERT INTO topics VALUES (1, 'Yürüyüş', 1, 'DTT description'), (2, 'Read', 1, ''), (3, 'Run', 1, ?)", """
                ### Loop Habit Tracker
                - Type: Numeric
                - Frequency: 2 per 7 day(s)
                - Unit: km
                - Target: at most 5.25
                """);
        source.update("INSERT INTO loop_habit_links VALUES ('uuid:existing-loop-id', 3)");
        long day = Instant.parse("2026-11-30T07:00:00Z").toEpochMilli();
        source.update("INSERT INTO entries VALUES (10, 1, ?, 1), (11, 1, ?, 2), (12, 1, ?, 0), (13, 3, ?, 0), (14, 3, ?, 0)",
                day, day + 1_800_000, day + 86_400_000, day, day + 86_400_000);
        source.update("INSERT INTO notes VALUES (10, 'first'), (11, 'second'), (12, 'neutral'), (13, ?), (14, ?)",
                "2.125\n\nMeasured", "Rest\n\nLoop status: Skipped");

        var exporter = new LoopExportService(source, new NamedParameterJdbcTemplate(source), new AppTimeZoneProvider() {
            @Override
            public ZoneId getZoneId() {
                return ZoneId.of("America/Los_Angeles");
            }
        });
        Path invalid = directory.resolve("invalid.db");
        assertThrows(ResponseStatusException.class, () -> exporter.writeBackup(List.of(2L, 99L), invalid));
        assertEquals(0, source.queryForObject("SELECT count(*) FROM loop_habit_links WHERE topic_id = 2", Integer.class));

        Path first = directory.resolve("first.db");
        exporter.writeBackup(List.of(1L, 3L, 1L), first);
        var exported = database(first);
        assertEquals("ok", exported.queryForObject("PRAGMA integrity_check", String.class));
        assertTrue(exported.queryForList("PRAGMA foreign_key_check").isEmpty());
        assertEquals(2, exported.queryForObject("SELECT freq_num FROM Habits WHERE name = 'Run'", Integer.class));
        assertEquals(5.25, exported.queryForObject("SELECT target_value FROM Habits WHERE name = 'Run'", Double.class));
        assertEquals(List.of(2, -1, 2125, 3), exported.queryForList("SELECT value FROM Repetitions ORDER BY habit, timestamp", Integer.class));

        LoopBackupReader.Backup backup;
        try (var input = Files.newInputStream(first)) {
            backup = new LoopBackupReader().read(input);
        }
        assertEquals(25, backup.version());
        assertEquals(List.of("Yürüyüş", "Run"), backup.habits().stream().map(LoopBackupReader.Habit::name).toList());
        var walk = backup.habits().get(0);
        assertEquals(LocalDate.of(2026, 11, 29), walk.entries().get(0).day());
        assertEquals("first\n\nDTT entry #11 (Warning)\nsecond", walk.entries().get(0).note());
        assertEquals("uuid:existing-loop-id", backup.habits().get(1).key());
        assertEquals("Rest\n\nLoop status: Skipped", backup.habits().get(1).entries().get(1).note());

        Path second = directory.resolve("second.db");
        exporter.writeBackup(List.of(1L), second);
        assertEquals(walk.key(), "uuid:" + database(second).queryForObject("SELECT uuid FROM Habits", String.class));
    }

    private static JdbcTemplate database(Path path) {
        var dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + path);
        return new JdbcTemplate(dataSource);
    }
}
