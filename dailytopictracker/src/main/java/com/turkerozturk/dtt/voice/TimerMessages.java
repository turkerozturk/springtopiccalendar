package com.turkerozturk.dtt.voice;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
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
    public enum Playback { ONCE, LOOP, SHUFFLE }
    public record Message(long id, String name, Kind kind, String content, boolean includeSubfolders) {
        // Built-in cues use negative IDs so they can share the speech cache with the saved catalog.
        boolean isDefault() {
            return id < 0;
        }
    }
    public record Assignment(Message message, Playback playback) {}
    public record Track(Path file, String key) {}

    public static final int MAX_AUDIO_PATH_LENGTH = 1000;
    private static final Map<String, String> AUDIO_TYPES = Map.of(
            "wav", "audio/wav", "mp3", "audio/mpeg", "ogg", "audio/ogg",
            "opus", "audio/ogg", "m4a", "audio/mp4", "flac", "audio/flac");
    private final JdbcTemplate db;
    private final VoiceSettings settings;

    public List<Message> catalog() {
        return db.query("SELECT id, name, kind, content, include_subfolders FROM messages ORDER BY name COLLATE NOCASE, id",
                (rs, row) -> new Message(rs.getLong("id"), rs.getString("name"),
                        Kind.valueOf(rs.getString("kind")), rs.getString("content"), rs.getBoolean("include_subfolders")));
    }

    public void save(long id, String name, Kind kind, String content, boolean includeSubfolders) {
        includeSubfolders = kind == Kind.AUDIO_FOLDER && includeSubfolders;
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
                sound(new Message(id, label, kind, value, includeSubfolders), null, null);
            } catch (IOException | IllegalArgumentException failure) {
                String expected = kind == Kind.AUDIO_FILE ? "a supported audio file" : "a folder containing a supported audio file";
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Choose " + expected + " inside the countdown music folder configured above.");
            }
        }
        if (id == 0) {
            db.update("INSERT INTO messages (name, kind, content, include_subfolders) VALUES (?, ?, ?, ?)", label, kind.name(), value, includeSubfolders ? 1 : 0);
        } else if (db.update("UPDATE messages SET name = ?, kind = ?, content = ?, include_subfolders = ? WHERE id = ?",
                label, kind.name(), value, includeSubfolders ? 1 : 0, id) == 0) {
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
    public void assign(long topicId, Map<Phase, Long> selections, Playback duringPlayback) {
        db.update("DELETE FROM topic_timer_messages WHERE topic_id = ?", topicId);
        selections.forEach((phase, id) -> {
            if (id == 0) return;
            var playback = phase == Phase.DURING ? duringPlayback : Playback.ONCE;
            int inserted = db.update("""
                    INSERT INTO topic_timer_messages (topic_id, phase, message_id, loop_playback, shuffle_tracks)
                    SELECT t.id, ?, m.id, ?, CASE WHEN m.kind = 'AUDIO_FOLDER' THEN ? ELSE 0 END
                    FROM topics t CROSS JOIN messages m WHERE t.id = ? AND m.id = ?
                    """, phase.name(), playback != Playback.ONCE ? 1 : 0, playback == Playback.SHUFFLE ? 1 : 0, topicId, id);
            if (inserted != 1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Topic or message no longer exists");
        });
    }

    public boolean usesDefaults(long topicId) {
        return db.query("SELECT use_default_timer_messages FROM topics WHERE id = ?",
                (rs, row) -> rs.getBoolean(1), topicId).stream().findFirst().orElse(false);
    }

    @Transactional
    public void saveTopicSettings(long topicId, boolean useDefaults, Map<Phase, Long> selections, Playback duringPlayback) {
        if (db.update("UPDATE topics SET use_default_timer_messages = ? WHERE id = ?", useDefaults ? 1 : 0, topicId) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!selections.isEmpty() && !(useDefaults && settings.defaultMessagesEnabled())) {
            assign(topicId, selections, duringPlayback);
        }
    }

    public Optional<Assignment> forPlayback(long topicId, Phase phase) {
        if (!(settings.defaultMessagesEnabled() && usesDefaults(topicId))) return find(topicId, phase);
        if (phase == Phase.DURING) {
            var folder = new Message(-3, "Default countdown music", Kind.AUDIO_FOLDER, ".", settings.defaultMusicIncludesSubfolders());
            return Optional.of(new Assignment(folder, settings.defaultMusicPlayback()));
        }
        return Optional.of(new Assignment(defaultSpeech(phase), Playback.ONCE));
    }

    private Message defaultSpeech(Phase phase) {
        return switch (phase) {
            case START -> new Message(-1, "Default opening", Kind.TEXT, settings.defaultStartMessage(), false);
            case END -> new Message(-2, "Default completion", Kind.TEXT, settings.defaultEndMessage(), false);
            case DURING -> throw new IllegalArgumentException("The default during cue is music");
        };
    }

    List<Message> spokenCatalog() {
        var spoken = new ArrayList<>(catalog().stream().filter(message -> message.kind() == Kind.TEXT).toList());
        if (settings.defaultMessagesEnabled()) {
            spoken.add(defaultSpeech(Phase.START));
            spoken.add(defaultSpeech(Phase.END));
        }
        return spoken;
    }

    public Optional<Assignment> find(long topicId, Phase phase) {
        return db.query("""
                SELECT m.id, m.name, m.kind, m.content, m.include_subfolders, tm.loop_playback, tm.shuffle_tracks
                FROM topic_timer_messages tm JOIN messages m ON m.id = tm.message_id
                JOIN topics t ON t.id = tm.topic_id
                WHERE t.id = ? AND tm.phase = ?
                """, (rs, row) -> {
                    var kind = Kind.valueOf(rs.getString("kind"));
                    var message = new Message(rs.getLong("id"), rs.getString("name"), kind, rs.getString("content"),
                            rs.getBoolean("include_subfolders"));
                    var playback = Playback.ONCE;
                    if (phase == Phase.DURING && rs.getBoolean("loop_playback")) {
                        playback = kind == Kind.AUDIO_FOLDER && rs.getBoolean("shuffle_tracks") ? Playback.SHUFFLE : Playback.LOOP;
                    }
                    return new Assignment(message, playback);
                }, topicId, phase.name()).stream().findFirst();
    }

    public Track shuffleTrack(String requestedTrack, String previousTrack) throws IOException {
        var folder = new Message(-3, "Default countdown music", Kind.AUDIO_FOLDER, ".", settings.defaultMusicIncludesSubfolders());
        try {
            return sound(folder, requestedTrack, previousTrack);
        } catch (IOException missing) {
            if (settings.defaultMusicFolder().equals(settings.musicRoot())) throw missing;
            return sound(new Message(0, "Music library", Kind.AUDIO_FOLDER, ".", folder.includeSubfolders()),
                    requestedTrack, previousTrack);
        }
    }

    public Track sound(Message message, String requestedTrack, String previousTrack) throws IOException {
        String folder = message.isDefault() ? settings.defaultMusicFolder() : settings.musicRoot();
        Path root = Path.of(folder).toRealPath();
        Path path = root.resolve(message.content()).toRealPath();
        if (!path.startsWith(root)) throw new IOException("Music path is outside its root");
        if (message.kind() == Kind.AUDIO_FILE && Files.isRegularFile(path) && mediaType(path) != null) {
            return new Track(path, trackKey(root.relativize(path)));
        }
        if (message.kind() != Kind.AUDIO_FOLDER || !Files.isDirectory(path)) {
            throw new IOException("No supported audio file");
        }

        var tracks = new LinkedHashMap<String, Path>();
        var visited = new HashSet<Path>();
        Files.walkFileTree(path, EnumSet.noneOf(FileVisitOption.class),
                message.includeSubfolders() ? Integer.MAX_VALUE : 1, new SimpleFileVisitor<Path>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                        Path real = dir.toRealPath();
                        return real.startsWith(path) && visited.add(real) ? FileVisitResult.CONTINUE : FileVisitResult.SKIP_SUBTREE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                        if (mediaType(file) == null) return FileVisitResult.CONTINUE;
                        try {
                            Path real = file.toRealPath();
                            if (real.startsWith(root) && Files.isRegularFile(real) && mediaType(real) != null) {
                                tracks.putIfAbsent(trackKey(root.relativize(real)), real);
                            }
                        } catch (IOException unavailable) {
                            // A file no longer available cannot be selected.
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
                        if (file.equals(path)) throw failure;
                        return FileVisitResult.CONTINUE;
                    }
                });

        if (tracks.isEmpty()) throw new IOException("No supported audio file");
        Path requested = requestedTrack == null ? null : tracks.get(requestedTrack);
        if (requested != null) return new Track(requested, requestedTrack);
        if (tracks.size() > 1 && previousTrack != null) tracks.remove(previousTrack);
        var choices = List.copyOf(tracks.keySet());
        String key = choices.get(ThreadLocalRandom.current().nextInt(choices.size()));
        return new Track(tracks.get(key), key);
    }

    private static String trackKey(Path relativePath) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(relativePath.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static String mediaType(Path path) {
        String name = path.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? null : AUDIO_TYPES.get(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
