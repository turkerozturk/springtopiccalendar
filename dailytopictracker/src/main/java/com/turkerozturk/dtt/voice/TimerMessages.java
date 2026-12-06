package com.turkerozturk.dtt.voice;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class TimerMessages {
    public enum Phase { START, DURING, END }
    public enum Kind { TEXT, AUDIO_FILE, AUDIO_FOLDER }
    public record Message(long id, String name, Kind kind, String content) {}
    public record Assignment(Message message, boolean loop) {}

    public static final int MAX_AUDIO_PATH_LENGTH = 1000;
    private static final Map<String, String> AUDIO_TYPES = Map.of(
            "wav", "audio/wav", "mp3", "audio/mpeg", "ogg", "audio/ogg",
            "opus", "audio/ogg", "m4a", "audio/mp4", "flac", "audio/flac");
    private final JdbcTemplate db;
    private final VoiceSettings settings;

    public List<Message> catalog() {
        return db.query("SELECT id, name, kind, content FROM messages ORDER BY name COLLATE NOCASE, id",
                (rs, row) -> new Message(rs.getLong("id"), rs.getString("name"),
                        Kind.valueOf(rs.getString("kind")), rs.getString("content")));
    }

    public void save(long id, String name, Kind kind, String content) {
        String label = name.strip();
        String value = content.strip();
        if (label.isEmpty() || label.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a message name of 1–120 characters.");
        }
        if (kind == Kind.TEXT) {
            int limit = settings.messageLength();
            if (value.isEmpty() || value.length() > limit) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter 1–" + limit + " characters of spoken text.");
            }
        } else {
            // Windows Explorer's Copy as path encloses the path in quotes.
            if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                value = value.substring(1, value.length() - 1);
            }
            if (value.isBlank() || value.length() > MAX_AUDIO_PATH_LENGTH) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter an audio path of 1–1,000 characters.");
            }
            try {
                sound(kind, value);
            } catch (IOException | IllegalArgumentException failure) {
                String expected = kind == Kind.AUDIO_FILE ? "a supported audio file" : "a folder containing a supported audio file";
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Choose " + expected + " inside the countdown music folder configured above.");
            }
        }
        if (id == 0) {
            db.update("INSERT INTO messages (name, kind, content) VALUES (?, ?, ?)", label, kind.name(), value);
        } else if (db.update("UPDATE messages SET name = ?, kind = ?, content = ? WHERE id = ?",
                label, kind.name(), value, id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }

    @Transactional
    public void delete(long id) {
        db.update("DELETE FROM topic_timer_messages WHERE message_id = ?", id);
        db.update("DELETE FROM messages WHERE id = ?", id);
    }

    public Map<String, Long> assignments(long topicId) {
        Map<String, Long> result = new java.util.HashMap<>();
        db.query("SELECT phase, message_id FROM topic_timer_messages WHERE topic_id = ?", rs -> {
            result.put(rs.getString("phase"), rs.getLong("message_id"));
        }, topicId);
        return result;
    }

    @Transactional
    public void assign(long topicId, Map<Phase, Long> selections, boolean duringLoop) {
        db.update("DELETE FROM topic_timer_messages WHERE topic_id = ?", topicId);
        selections.forEach((phase, id) -> {
            if (id == 0) return;
            int inserted = db.update("""
                    INSERT INTO topic_timer_messages (topic_id, phase, message_id, loop_playback)
                    SELECT t.id, ?, m.id, ? FROM topics t CROSS JOIN messages m WHERE t.id = ? AND m.id = ?
                    """, phase.name(), phase == Phase.DURING && duringLoop ? 1 : 0, topicId, id);
            if (inserted != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Topic or message no longer exists");
        });
    }

    public Optional<Assignment> find(long topicId, Phase phase) {
        return db.query("""
                SELECT m.id, m.name, m.kind, m.content, tm.loop_playback
                FROM topic_timer_messages tm JOIN messages m ON m.id = tm.message_id
                JOIN topics t ON t.id = tm.topic_id
                WHERE t.id = ? AND tm.phase = ?
                """, (rs, row) -> new Assignment(new Message(rs.getLong("id"), rs.getString("name"),
                        Kind.valueOf(rs.getString("kind")), rs.getString("content")),
                        phase == Phase.DURING && rs.getBoolean("loop_playback")), topicId, phase.name())
                .stream().findFirst();
    }

    public Path sound(Kind kind, String content) throws IOException {
        Path root = Path.of(settings.musicRoot()).toRealPath();
        Path path = root.resolve(content).toRealPath();
        if (!path.startsWith(root)) throw new IOException("Music path is outside its root");
        if (kind == Kind.AUDIO_FILE && Files.isRegularFile(path) && mediaType(path) != null) return path;
        if (kind == Kind.AUDIO_FOLDER && Files.isDirectory(path)) {
            // Real paths of files must also stay inside the configured root.
            try (var entries = Files.list(path)) {
                var tracks = entries.filter(file -> mediaType(file) != null)
                        .map(TimerMessages::realPath).flatMap(Optional::stream)
                        .filter(file -> file.startsWith(root) && Files.isRegularFile(file) && mediaType(file) != null)
                        .toList();
                if (!tracks.isEmpty()) return tracks.get(ThreadLocalRandom.current().nextInt(tracks.size()));
            }
        }
        throw new IOException("No supported audio file");
    }

    private static Optional<Path> realPath(Path path) {
        try {
            return Optional.of(path.toRealPath());
        } catch (IOException unavailable) {
            return Optional.empty();
        }
    }

    public static String mediaType(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? null : AUDIO_TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
