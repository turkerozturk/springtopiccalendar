package com.turkerozturk.dtt.exports;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class LoopExportService {
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate namedJdbc;
    private final AppTimeZoneProvider timeZone;

    public TopicChoice topic(long id) {
        return jdbc.query("""
                SELECT t.id, t.name, c.name, t.description
                FROM topics t JOIN categories c ON c.id = t.category_id WHERE t.id = ?
                """, (row, index) -> new TopicChoice(row.getLong(1), name(row.getString(2), row.getLong(1)),
                row.getString(3), text(row.getString(4))), id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found."));
    }

    @Transactional(rollbackFor = SQLException.class)
    public void writeBackup(List<Long> selectedIds, Path destination) throws SQLException {
        var ids = selectedIds.stream().distinct().toList();
        if (ids.isEmpty() || ids.size() > 2_000 || ids.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select between 1 and 2000 topics.");
        }
        var selected = namedJdbc.query("""
                SELECT t.id, t.name, c.name, t.description
                FROM topics t JOIN categories c ON c.id = t.category_id
                WHERE t.id IN (:ids)
                """, Map.of("ids", ids), rows -> {
            var result = new LinkedHashMap<Long, TopicChoice>();
            while (rows.next()) {
                long id = rows.getLong(1);
                result.put(id, new TopicChoice(id, name(rows.getString(2), id), rows.getString(3), text(rows.getString(4))));
            }
            return result;
        });
        if (selected.size() != ids.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "One or more selected topics were removed. Select them again.");
        }

        ZoneId zone = timeZone.getZoneId();
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + destination); var schema = db.createStatement()) {
            schema.execute("PRAGMA foreign_keys = ON");
            db.setAutoCommit(false);
            // Loop 2.3.2 rejects files with a version above 25.
            schema.execute("PRAGMA user_version = 25");
            schema.execute("""
                    CREATE TABLE Habits (
                        id INTEGER PRIMARY KEY AUTOINCREMENT, archived INTEGER, color INTEGER,
                        description TEXT, freq_den INTEGER, freq_num INTEGER, highlight INTEGER,
                        name TEXT, position INTEGER, reminder_hour INTEGER, reminder_min INTEGER,
                        reminder_days INTEGER NOT NULL DEFAULT 127, type INTEGER NOT NULL DEFAULT 0,
                        target_type INTEGER NOT NULL DEFAULT 0, target_value REAL NOT NULL DEFAULT 0,
                        unit TEXT NOT NULL DEFAULT '', question TEXT, uuid TEXT
                    )
                    """);
            schema.execute("""
                    CREATE TABLE Repetitions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT, habit INTEGER NOT NULL REFERENCES Habits(id),
                        timestamp INTEGER NOT NULL, value INTEGER NOT NULL, notes TEXT
                    )
                    """);
            schema.execute("CREATE UNIQUE INDEX idx_repetitions_habit_timestamp ON Repetitions(habit, timestamp)");
            schema.execute("CREATE TABLE Events (id INTEGER PRIMARY KEY AUTOINCREMENT, timestamp INTEGER, message TEXT, server_id INTEGER)");

            try (var habits = db.prepareStatement("""
                    INSERT INTO Habits (id, name, description, question, freq_num, freq_den, color, position,
                        highlight, archived, type, target_type, target_value, unit, uuid)
                    VALUES (?, ?, ?, '', ?, ?, 0, ?, 0, ?, ?, ?, ?, ?, ?)
                    """); var repetitions = db.prepareStatement("""
                    INSERT INTO Repetitions (habit, timestamp, value, notes) VALUES (?, ?, ?, ?)
                    """)) {
                for (int position = 0; position < ids.size(); position++) {
                    var topic = selected.get(ids.get(position));
                    int habitId = position + 1;
                    var settings = LoopExportFormat.settings(topic.description());
                    habits.setInt(1, habitId);
                    habits.setString(2, topic.name());
                    habits.setString(3, topic.description());
                    habits.setInt(4, settings.numerator());
                    habits.setInt(5, settings.denominator());
                    habits.setInt(6, position);
                    habits.setInt(7, settings.archived() ? 1 : 0);
                    habits.setInt(8, settings.numeric() ? 1 : 0);
                    habits.setInt(9, settings.targetType());
                    habits.setDouble(10, settings.target());
                    habits.setString(11, settings.unit());
                    habits.setString(12, loopUuid(topic.id()));
                    habits.executeUpdate();

                    for (var entry : entries(topic.id(), zone, settings).entrySet()) {
                        long millis = entry.getKey().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
                        repetitions.setInt(1, habitId);
                        repetitions.setLong(2, millis);
                        repetitions.setInt(3, entry.getValue().value());
                        repetitions.setString(4, entry.getValue().notes());
                        repetitions.addBatch();
                    }
                    repetitions.executeBatch();
                }
            }
            db.commit();
        }
    }

    private String loopUuid(long topicId) {
        String uuid = jdbc.queryForObject("""
                SELECT MIN(substr(source_key, 6)) FROM loop_habit_links
                WHERE topic_id = ? AND source_key LIKE 'uuid:%' AND length(source_key) > 5
                """, String.class, topicId);
        if (uuid != null) return uuid;
        uuid = UUID.randomUUID().toString();
        jdbc.update("INSERT INTO loop_habit_links (source_key, topic_id) VALUES (?, ?)", "uuid:" + uuid, topicId);
        return uuid;
    }

    private Map<LocalDate, LoopExportFormat.Repetition> entries(long topicId, ZoneId zone,
                                                               LoopExportFormat.HabitSettings settings) {
        return jdbc.query("""
                SELECT e.id, e.date_millis_ymd, e.status, n.content
                FROM entries e LEFT JOIN notes n ON n.entry_id = e.id
                WHERE e.topic_id = ? AND e.date_millis_ymd IS NOT NULL
                ORDER BY e.date_millis_ymd, e.id
                """, rows -> {
            var result = new LinkedHashMap<LocalDate, LoopExportFormat.Repetition>();
            while (rows.next()) {
                LocalDate day = Instant.ofEpochMilli(rows.getLong(2)).atZone(zone).toLocalDate();
                if (day.getYear() < 1 || day.getYear() > 9999) continue;
                int status = rows.getInt(3);
                String note = text(rows.getString(4));
                var first = result.get(day);
                if (first == null) {
                    result.put(day, LoopExportFormat.repetition(status, note, settings));
                } else {
                    String extra = "DTT entry #" + rows.getLong(1) + " (" + LoopExportFormat.statusLabel(status) + ")";
                    if (!note.isEmpty()) extra += "\n" + note;
                    result.put(day, new LoopExportFormat.Repetition(first.value(), LoopExportFormat.append(first.notes(), extra)));
                }
            }
            return result;
        }, topicId);
    }

    private static String name(String value, long id) {
        return value == null || value.isBlank() ? "Topic #" + id : value;
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    public record TopicChoice(long id, String name, String category, String description) {}
}
