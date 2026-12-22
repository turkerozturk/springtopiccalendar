package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.game.MovePicker.Preferences;
import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.CategoryProfileService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class DailyGameService {
    private final NamedParameterJdbcTemplate jdbc;
    private final EntryRepository entries;
    private final TopicService topics;
    private final CategoryProfileService profiles;
    private final CountdownSettings countdown;
    private final TopicMoves moves;

    public enum Action {
        START, RESUME, CHECK_OFF, SKIP, DONE, PROGRESS, STUCK, COUNTDOWN, CLOSE, REOPEN, RETRY
    }

    public record Score(long points, long total, long done, long unmarked, long warning) {}
    public record Reply(String message, String unsavedStep) {
        Reply(String message) { this(message, null); }
    }
    public record Turn(long topicId, String name, String category, String state, boolean small) {}
    public record Timer(long entryId, int seconds, String alarmSound) {}
    public record Board(boolean closed, Score score, MovePicker.Options options, Turn active, MovePlan activePlan,
                        Timer timer, List<Turn> outcomes) {}

    @Transactional(readOnly = true)
    public Board board(LocalDate day) {
        return board(day, new Preferences(0, null, null, 0));
    }

    @Transactional(readOnly = true)
    public Board board(LocalDate day, Preferences preferences) {
        Map<String, Object> dates = dayParams(day);
        boolean closed = closed(dates);
        Score score = jdbc.queryForObject("""
                SELECT coalesce(sum(CASE WHEN e.status = 1 THEN max(0, coalesce(e.weight_snapshot, t.weight) + 1) ELSE 0 END), 0) AS points,
                       count(*) AS total,
                       count(CASE WHEN e.status = 1 THEN 1 END) AS done,
                       count(CASE WHEN e.status = 0 THEN 1 END) AS unmarked,
                       count(CASE WHEN e.status = 2 THEN 1 END) AS warning
                FROM entries e
                JOIN topics t ON t.id = e.topic_id
                WHERE e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                """, dates, (row, n) -> new Score(row.getLong("points"), row.getLong("total"),
                row.getLong("done"), row.getLong("unmarked"), row.getLong("warning")));
        List<Turn> turns = jdbc.query("""
                SELECT g.topic_id, t.name, c.name AS category, g.state, g.small
                FROM game_turns g
                JOIN topics t ON t.id = g.topic_id
                JOIN categories c ON c.id = t.category_id
                WHERE g.day = :day
                ORDER BY t.name COLLATE NOCASE, t.id
                """, dates, (row, n) -> new Turn(row.getLong("topic_id"), row.getString("name"),
                row.getString("category"), row.getString("state"), row.getBoolean("small")));
        Turn active = turns.stream().filter(turn -> turn.state().equals("ACTIVE")).findFirst().orElse(null);
        var options = closed || active != null ? MovePicker.Options.empty() : suggest(day, preferences);
        var activePlan = active == null ? null : moves.get(active.topicId());
        Timer timer = closed || active == null ? null : findEntry(day, active.topicId())
                .map(entry -> {
                    var topic = entry.getTopic();
                    int seconds = Objects.requireNonNullElse(topic.getCountdownSeconds(), countdown.defaultSeconds());
                    if (preferences.minutes() > 0) seconds = Math.min(seconds, preferences.minutes() * 60);
                    if (active.small()) seconds = Math.min(seconds, 120);
                    return new Timer(entry.getId(), seconds, topic.getCountdownAlarmSound());
                }).orElse(null);
        return new Board(closed, score, options, active, activePlan, timer,
                turns.stream().filter(turn -> !turn.state().equals("ACTIVE")).toList());
    }

    @Transactional
    public Reply act(LocalDate day, Action action, Long topicId, boolean small, Preferences preferences,
                     String nextStep, Long revision) {
        String draft = action == Action.PROGRESS || action == Action.STUCK ? MovePlan.checkedStep(nextStep) : null;
        Map<String, Object> dates = dayParams(day);
        // Take SQLite's write lock before checking the current turn and entry state.
        jdbc.update("INSERT INTO game_days(day) VALUES (:day) ON CONFLICT(day) DO NOTHING", dates);
        boolean closed = closed(dates);
        if (action == Action.REOPEN) {
            jdbc.update("UPDATE game_days SET closed = 0 WHERE day = :day", dates);
            return new Reply("Day reopened.");
        }
        if (closed) return new Reply("Reopen this day to play another turn.", draft);
        if (action == Action.CLOSE) {
            jdbc.update("UPDATE game_days SET closed = 1 WHERE day = :day", dates);
            return new Reply("Day closed. You can reopen it at any time.");
        }
        if (topicId == null) return new Reply("Choose a topic for this turn.", draft);
        Map<String, Object> turn = Map.of("day", day.toString(), "topic", topicId, "small", small);
        if (action == Action.RETRY) {
            jdbc.update("""
                    DELETE FROM game_turns WHERE day = :day AND topic_id = :topic
                    AND state <> 'ACTIVE'
                    """, turn);
            return new Reply("Topic can be suggested again if it still qualifies.");
        }
        if (action == Action.START || action == Action.SKIP || action == Action.RESUME || action == Action.CHECK_OFF) {
            boolean active = count("SELECT count(*) FROM game_turns WHERE day = :day AND state = 'ACTIVE'", dates) != 0;
            if (active) return new Reply("Finish your current turn first.");
            var options = suggest(day, preferences);
            var choice = action == Action.RESUME
                    ? options.resume().stream().filter(c -> c.topicId() == topicId).findFirst().orElse(null)
                    : options.suggestion();
            if (choice == null || choice.topicId() != topicId || !choice.plan().moveRevision().equals(revision)) {
                return new Reply("The suggestion changed. Review the current turn.");
            }
            boolean check = action == Action.CHECK_OFF;
            if (check && choice.plan().purpose() != MovePlan.Purpose.CHECK) return new Reply("Review this suggestion first.");
            jdbc.update("""
                    INSERT INTO game_turns(day, topic_id, state, small)
                    VALUES (:day, :topic, :state, :small)
                    ON CONFLICT(day, topic_id) DO UPDATE SET state=excluded.state, small=excluded.small
                    WHERE game_turns.state IN ('PROGRESS','STUCK')
                    """, Map.of("day", day.toString(), "topic", topicId, "small", small,
                    "state", check ? "DONE" : action == Action.SKIP ? "SKIPPED" : "ACTIVE"));
            if (check) {
                logEntry(day, topicId, true);
                moves.setStep(topicId, revision, "");
                return new Reply("Checked off. No time added.");
            }
            return new Reply(action == Action.SKIP ? "Skipped for this day." : "Turn started.");
        }
        if (count("SELECT count(*) FROM game_turns WHERE day = :day AND topic_id = :topic AND state = 'ACTIVE'", turn) == 0) {
            return new Reply("This turn has changed. Review the current day.", draft);
        }
        if (action == Action.COUNTDOWN) {
            logEntry(day, topicId, false);
            return new Reply("Countdown ready.");
        }
        if (revision == null || !moves.get(topicId).moveRevision().equals(revision)) {
            return new Reply("The next step changed in another tab. Review it before finishing this turn.", draft);
        }
        // Done retires the displayed step. Progress and obstacles carry it into the next turn.
        moves.setStep(topicId, revision, action == Action.DONE ? "" : nextStep);
        if (action == Action.DONE || action == Action.PROGRESS) {
            logEntry(day, topicId, action == Action.DONE);
        }
        jdbc.update("UPDATE game_turns SET state = :state WHERE day = :day AND topic_id = :topic",
                Map.of("day", day.toString(), "topic", topicId, "state", action.name()));
        return new Reply(switch (action) {
            case DONE -> "Marked done. Here is your next move.";
            case PROGRESS -> "Progress logged. Here is your next move.";
            default -> "Obstacle logged for this turn. Here is your next move.";
        });
    }

    private MovePicker.Options suggest(LocalDate day, Preferences prefs) {
        Map<String, Object> params = new HashMap<>(dayParams(day));
        params.put("profile", profiles.getActiveProfileId().orElse(-1L));
        var now = ZonedDateTime.now(AppTimeZoneProvider.getZone());
        return MovePicker.find(jdbc, params, prefs, day.equals(now.toLocalDate()) ? now.toLocalTime() : null);
    }

    private Optional<Entry> findEntry(LocalDate day, long topicId) {
        return entries.findByTopicIdAndDateInterval(topicId, start(day), start(day.plusDays(1)) - 1)
                .stream().findFirst();
    }

    private void logEntry(LocalDate day, long topicId, boolean done) {
        Entry entry = findEntry(day, topicId).orElseGet(() -> {
            Entry created = new Entry();
            created.setTopic(topics.getTopicById(topicId).orElseThrow());
            created.setDateMillisYmd(start(day));
            Note note = new Note();
            note.setEntry(created);
            note.setContent("");
            created.setNote(note);
            return created;
        });
        if (entry.getId() != null && (!done || Objects.equals(entry.getStatus(), 1))) return;
        entry.setStatus(done ? 1 : 0);
        entries.saveAndFlush(entry);
        topics.updateTopicStatus(topicId);
    }

    private boolean closed(Map<String, Object> dates) {
        return count("SELECT count(*) FROM game_days WHERE day = :day AND closed = 1", dates) != 0;
    }

    private long count(String query, Map<String, Object> params) {
        return jdbc.queryForObject(query, params, Long.class);
    }

    private static Map<String, Object> dayParams(LocalDate day) {
        return Map.of("day", day.toString(), "start", start(day), "end", start(day.plusDays(1)));
    }

    private static long start(LocalDate day) {
        return day.atStartOfDay(AppTimeZoneProvider.getZone()).toInstant().toEpochMilli();
    }
}
