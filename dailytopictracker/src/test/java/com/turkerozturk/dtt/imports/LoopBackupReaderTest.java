package com.turkerozturk.dtt.imports;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class LoopBackupReaderTest {
    @TempDir Path temp;
    private final LoopBackupReader reader = new LoopBackupReader();

    @Test
    void readsModernStatusesQuantitiesAndNotesWithoutChangingTheSource() throws Exception {
        Path file = database("modern.db", """
                PRAGMA user_version = 26;
                CREATE TABLE Habits (
                    id INTEGER PRIMARY KEY, name TEXT, description TEXT, freq_num INTEGER, freq_den INTEGER,
                    archived INTEGER, type INTEGER, uuid TEXT, question TEXT, unit TEXT, target_type INTEGER,
                    target_value REAL, category TEXT
                );
                CREATE TABLE Repetitions (id INTEGER PRIMARY KEY, habit INTEGER, timestamp INTEGER, value INTEGER, notes TEXT);
                INSERT INTO Habits VALUES (1, 'Walk', 'Outdoor', 3, 7, 0, 0, 'one', 'Walk?', '', 0, 0, 'Exercise');
                INSERT INTO Habits VALUES (2, 'Water', '', 1, 1, 1, 1, 'two', '', 'l', 1, 2.5, '');
                INSERT INTO Repetitions VALUES (1, 1, 1735689600000, 2, 'Done note');
                INSERT INTO Repetitions VALUES (2, 1, 1735776000000, 0, '');
                INSERT INTO Repetitions VALUES (3, 1, 1735862400000, 3, 'Vacation');
                INSERT INTO Repetitions VALUES (4, 1, 1735948800000, 1, '');
                INSERT INTO Repetitions VALUES (5, 1, 1736035200000, -1, 'Unknown note');
                INSERT INTO Repetitions VALUES (6, 2, 1735689600000, 1250, 'One big bottle');
                INSERT INTO Repetitions VALUES (7, 2, 1735776000000, 0, '');
                INSERT INTO Repetitions VALUES (8, 2, 1735862400000, -1, '');
                """);
        byte[] original = Files.readAllBytes(file);
        var backup = read(file);
        assertEquals(26, backup.version());
        assertEquals(0, backup.ignoredRows());
        var walk = backup.habits().get(0);
        assertEquals("uuid:one", walk.key());
        assertTrue(walk.description().contains("3 per 7"));
        assertTrue(walk.description().contains("Category: Exercise"));
        assertEquals(LocalDate.of(2025, 1, 1), walk.entries().get(0).day());
        assertEquals("Done note", walk.entries().get(0).note());
        assertEquals(java.util.List.of(1, 2, 0, 0, 0), walk.entries().stream().map(LoopBackupReader.Repetition::status).toList());
        assertEquals("Vacation\n\nLoop status: Skipped", walk.entries().get(2).note());
        assertTrue(walk.entries().get(3).note().contains("automatic"));
        assertTrue(walk.entries().get(4).note().contains("Unknown"));
        var water = backup.habits().get(1);
        assertTrue(water.description().contains("Unit: l"));
        assertTrue(water.description().contains("Target: at most 2.5"));
        assertTrue(water.description().contains("Archived in Loop"));
        assertEquals("1.25\n\nOne big bottle", water.entries().get(0).note());
        assertEquals("0", water.entries().get(1).note());
        assertEquals("Loop status: Unknown", water.entries().get(2).note());
        assertArrayEquals(original, Files.readAllBytes(file));
    }

    @Test
    void readsLegacyRepetitionsAndSkipsDuplicatesAndOrphans() throws Exception {
        Path file = database("legacy.db", """
                PRAGMA user_version = 12;
                CREATE TABLE Habits (id INTEGER PRIMARY KEY, name TEXT, description TEXT, freq_num INTEGER, freq_den INTEGER, archived INTEGER);
                CREATE TABLE Repetitions (id INTEGER PRIMARY KEY, habit INTEGER, timestamp INTEGER);
                INSERT INTO Habits VALUES (1, 'Focus', '', 1, 1, 0);
                INSERT INTO Repetitions VALUES (1, 1, 1735689600000);
                INSERT INTO Repetitions VALUES (2, 1, 1735693200000);
                INSERT INTO Repetitions VALUES (3, 999, 1735689600000);
                """);
        var backup = read(file);
        assertEquals(2, backup.ignoredRows());
        assertEquals(1, backup.habits().get(0).entries().size());
        assertEquals(1, backup.habits().get(0).entries().get(0).status());
        assertTrue(backup.habits().get(0).key().matches("file:[a-f0-9]{64}:1"));
        assertEquals(backup.habits().get(0).key(), read(file).habits().get(0).key());
    }

    @Test
    void rejectsOtherFilesAndUnexpectedSchemas() throws Exception {
        assertThrows(LoopBackupReader.InvalidBackup.class,
                () -> reader.read(new ByteArrayInputStream("not SQLite".getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        Path file = database("foreign.db", "PRAGMA user_version = 26; CREATE TABLE Topics (id INTEGER PRIMARY KEY);");
        assertThrows(LoopBackupReader.InvalidBackup.class, () -> read(file));
    }

    private LoopBackupReader.Backup read(Path file) throws Exception {
        try (var input = Files.newInputStream(file)) {
            return reader.read(input);
        }
    }

    private Path database(String name, String sql) throws Exception {
        Path file = temp.resolve(name);
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var statement = db.createStatement()) {
            for (String command : sql.split(";")) {
                if (!command.isBlank()) statement.execute(command);
            }
        }
        return file;
    }
}
