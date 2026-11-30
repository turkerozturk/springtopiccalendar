package com.turkerozturk.dtt.imports;

import org.sqlite.SQLiteConfig;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class LoopBackupReader {
    public static final int MAX_BYTES = 10_000 * 1024;
    private static final int MAX_HABITS = 2_000;
    private static final int MAX_REPETITIONS = 200_000;
    private static final byte[] SQLITE_HEADER = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);

    public Backup read(InputStream upload) throws IOException {
        Path temp = Files.createTempFile("dtt-loop-", ".db");
        try {
            String fingerprint = copySqlite(upload, temp);
            var config = new SQLiteConfig();
            config.setReadOnly(true);
            try (var db = DriverManager.getConnection("jdbc:sqlite:" + temp.toUri() + "?mode=ro&immutable=1",
                    config.toProperties()); var statement = db.createStatement()) {
                statement.execute("PRAGMA trusted_schema = OFF");
                statement.execute("PRAGMA query_only = ON");
                int version;
                try (var rows = statement.executeQuery("PRAGMA user_version")) {
                    rows.next();
                    version = rows.getInt(1);
                }
                if (version < 9 || version > 26) {
                    throw new InvalidBackup("Unsupported Loop database version. Use a Loop SQLite backup (versions 9–26).");
                }
                validateTables(db);
                var habits = readHabits(db, fingerprint);
                int ignored = readRepetitions(db, habits);
                return new Backup(version, habits.values().stream().map(HabitBuilder::build).toList(), ignored);
            } catch (SQLException e) {
                throw new InvalidBackup("The SQLite file could not be read as a Loop backup.", e);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String copySqlite(InputStream source, Path temp) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        var input = new DigestInputStream(source, sha);
        byte[] header = input.readNBytes(SQLITE_HEADER.length);
        if (!Arrays.equals(header, SQLITE_HEADER)) {
            throw new InvalidBackup("Choose a SQLite database backup exported from Loop Habit Tracker.");
        }
        try (var output = Files.newOutputStream(temp)) {
            output.write(header);
            byte[] buffer = new byte[8192];
            int count, size = header.length;
            while ((count = input.read(buffer)) != -1) {
                size += count;
                if (size > MAX_BYTES) throw new InvalidBackup("The Loop backup exceeds the upload limit.");
                output.write(buffer, 0, count);
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    private static void validateTables(Connection db) throws SQLException, InvalidBackup {
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("""
                     SELECT sql FROM sqlite_schema
                     WHERE type = 'table' AND lower(name) IN ('habits', 'repetitions')
                     """)) {
            int count = 0;
            while (rows.next()) {
                String sql = rows.getString(1).strip().toUpperCase(Locale.ROOT);
                if (!sql.startsWith("CREATE TABLE ")) break;
                count++;
            }
            if (count != 2) throw new InvalidBackup("The backup must contain Loop's Habits and Repetitions tables.");
        }
    }

    private static Map<Long, HabitBuilder> readHabits(Connection db, String fingerprint)
            throws SQLException, InvalidBackup {
        var columns = columns(db, "Habits");
        var habits = new LinkedHashMap<Long, HabitBuilder>();
        var identities = new HashSet<String>();
        String sql = "SELECT id, name, description, freq_num, freq_den, archived, "
                + optional(columns, "type", "0") + ", "
                + optional(columns, "question", "''") + ", "
                + optional(columns, "uuid", "NULL") + ", "
                + optional(columns, "unit", "''") + ", "
                + optional(columns, "target_type", "0") + ", "
                + optional(columns, "target_value", "NULL") + ", "
                + optional(columns, "category", "''") + " FROM Habits ORDER BY id";
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                if (habits.size() >= MAX_HABITS) throw new InvalidBackup("The backup contains too many habits.");
                long id = rows.getLong("id");
                String name = text(rows, "name").strip();
                if (name.isEmpty()) name = "Loop habit #" + id;
                String uuid = text(rows, "uuid").strip().toLowerCase(Locale.ROOT);
                String key = uuid.isBlank() ? "file:" + fingerprint + ":" + id : "uuid:" + uuid;
                int type = rows.getInt("type");
                if ((type != 0 && type != 1) || id <= 0 || !identities.add(key) || habits.containsKey(id)) {
                    throw new InvalidBackup("The backup contains a habit with an unknown type or duplicate identity.");
                }
                habits.put(id, new HabitBuilder(key, name, description(rows, type), type == 1));
            }
        }
        return habits;
    }

    private static int readRepetitions(Connection db, Map<Long, HabitBuilder> habits)
            throws SQLException, InvalidBackup {
        var columns = columns(db, "Repetitions");
        String sql = "SELECT habit, timestamp, " + optional(columns, "value", "2") + ", "
                + optional(columns, "notes", "''") + " FROM Repetitions ORDER BY id";
        int total = 0, ignored = 0;
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                if (++total > MAX_REPETITIONS) throw new InvalidBackup("The backup contains too many repetitions.");
                HabitBuilder habit = habits.get(rows.getLong("habit"));
                long timestamp = rows.getLong("timestamp");
                if (habit == null || rows.wasNull()) {
                    ignored++;
                    continue;
                }
                // Loop encodes the calendar day on a UTC timeline, regardless of where it was recorded.
                LocalDate day = Instant.ofEpochMilli(timestamp).atOffset(ZoneOffset.UTC).toLocalDate();
                if (day.getYear() < 1 || day.getYear() > 9999) {
                    ignored++;
                    continue;
                }
                long value = rows.getLong("value");
                if (rows.wasNull()) value = -1;
                if (habit.entries.putIfAbsent(day, repetition(day, value, text(rows, "notes"), habit.numeric)) != null) {
                    ignored++;
                }
            }
        }
        return ignored;
    }

    private static Repetition repetition(LocalDate day, long value, String note, boolean numeric) {
        if (numeric && value != -1 && value != 3) {
            String quantity = BigDecimal.valueOf(value, 3).stripTrailingZeros().toPlainString();
            return new Repetition(day, 0, join(quantity, note, "\n\n"));
        }
        if (!numeric && value == 2) return new Repetition(day, 1, note);
        if (!numeric && value == 0) return new Repetition(day, 2, note);
        String details = switch ((int) value) {
            case -1 -> "Unknown";
            case 1 -> "Not scheduled (automatic)";
            case 3 -> "Skipped";
            default -> "Value " + value;
        };
        return new Repetition(day, 0, join(note, "Loop status: " + details, "\n\n"));
    }

    private static String description(ResultSet rows, int type) throws SQLException {
        String description = text(rows, "description");
        String question = text(rows, "question");
        if (!question.equals(description)) description = join(description, question, "\n\n");
        var metadata = new StringBuilder("### Loop Habit Tracker");
        int numerator = rows.getInt("freq_num");
        int denominator = rows.getInt("freq_den");
        if (numerator > 0 && denominator > 0) {
            metadata.append("\n- Frequency: ").append(numerator).append(" per ").append(denominator).append(" day(s)");
        }
        if (type == 1) {
            metadata.append("\n- Type: Numeric");
            String unit = text(rows, "unit");
            if (!unit.isBlank()) metadata.append("\n- Unit: ").append(unit);
            String target = text(rows, "target_value");
            if (!target.isBlank()) metadata.append("\n- Target: ")
                    .append(rows.getInt("target_type") == 1 ? "at most " : "at least ").append(target);
        }
        String category = text(rows, "category");
        if (!category.isBlank()) metadata.append("\n- Category: ").append(category);
        if (rows.getInt("archived") != 0) metadata.append("\n- Archived in Loop");
        return join(description, metadata.toString(), "\n\n");
    }

    private static Set<String> columns(Connection db, String table) throws SQLException {
        var names = new HashSet<String>();
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rows.next()) names.add(rows.getString("name").toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private static String optional(Set<String> columns, String name, String fallback) {
        return columns.contains(name) ? name : fallback + " AS " + name;
    }

    private static String text(ResultSet rows, String column) throws SQLException {
        String text = rows.getString(column);
        return text == null ? "" : text;
    }

    private static String join(String first, String second, String separator) {
        if (first.isEmpty()) return second;
        if (second.isEmpty()) return first;
        return first + separator + second;
    }

    public record Backup(int version, List<Habit> habits, int ignoredRows) {}
    public record Habit(String key, String name, String description, boolean numeric, List<Repetition> entries) {}
    public record Repetition(LocalDate day, int status, String note) {}

    private static class HabitBuilder {
        final String key;
        final String name;
        final String description;
        final boolean numeric;
        final Map<LocalDate, Repetition> entries = new LinkedHashMap<>();

        HabitBuilder(String key, String name, String description, boolean numeric) {
            this.key = key;
            this.name = name;
            this.description = description;
            this.numeric = numeric;
        }

        Habit build() {
            return new Habit(key, name, description, numeric, List.copyOf(entries.values()));
        }
    }

    public static class InvalidBackup extends IOException {
        InvalidBackup(String message) { super(message); }
        InvalidBackup(String message, Throwable cause) { super(message, cause); }
    }
}
