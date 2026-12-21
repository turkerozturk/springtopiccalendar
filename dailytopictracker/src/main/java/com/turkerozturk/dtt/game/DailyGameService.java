package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.CategoryProfileService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Objects;

@Service
@RequiredArgsConstructor
public class DailyGameService {
    private final NamedParameterJdbcTemplate jdbc;
    private final EntryRepository entries;
    private final TopicService topics;
    private final CategoryProfileService profiles;
    private final CountdownSettings countdown;

    public enum Action {
        START, SKIP, DONE, PROGRESS, STUCK, COUNTDOWN, CLOSE, REOPEN, RETRY
    }

    public record Score(long points, long total, long done, long unmarked, long warning) {}
    public record Suggestion(long topicId, String name, String category, int weight, String reason) {}
    public record Turn(long topicId, String name, String category, String state, boolean small) {}
    public record Timer(long entryId, int seconds, String alarmSound) {}
    public record Board(boolean closed, Score score, Suggestion suggestion, Turn active, Timer timer, List<Turn> outcomes) {}

    @Transactional(readOnly = true)
    public Board board(LocalDate day) {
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
        Suggestion suggestion = closed || active != null ? null : suggest(day);
        Timer timer = closed || active == null ? null : findEntry(day, active.topicId())
                .map(entry -> {
                    var topic = entry.getTopic();
                    int seconds = Objects.requireNonNullElse(topic.getCountdownSeconds(), countdown.defaultSeconds());
                    return new Timer(entry.getId(), active.small() ? Math.min(seconds, 120) : seconds,
                            topic.getCountdownAlarmSound());
                }).orElse(null);
        return new Board(closed, score, suggestion, active, timer,
                turns.stream().filter(turn -> !turn.state().equals("ACTIVE")).toList());
    }

    @Transactional
    public String act(LocalDate day, Action action, Long topicId, boolean small) {
        Map<String, Object> dates = dayParams(day);
        // Take SQLite's write lock before checking the current turn and entry state.
        jdbc.update("INSERT INTO game_days(day) VALUES (:day) ON CONFLICT(day) DO NOTHING", dates);
        boolean closed = closed(dates);
        if (action == Action.REOPEN) {
            jdbc.update("UPDATE game_days SET closed = 0 WHERE day = :day", dates);
            return "Day reopened.";
        }
        if (closed) return "Reopen this day to play another turn.";
        if (action == Action.CLOSE) {
            jdbc.update("UPDATE game_days SET closed = 1 WHERE day = :day", dates);
            return "Day closed. You can reopen it at any time.";
        }
        if (topicId == null) return "Choose a topic for this turn.";
        Map<String, Object> turn = Map.of("day", day.toString(), "topic", topicId, "small", small);
        if (action == Action.RETRY) {
            jdbc.update("""
                    DELETE FROM game_turns WHERE day = :day AND topic_id = :topic
                    AND state <> 'ACTIVE'
                    """, turn);
            return "Topic can be suggested again if it still qualifies.";
        }
        if (action == Action.START || action == Action.SKIP) {
            boolean active = count("SELECT count(*) FROM game_turns WHERE day = :day AND state = 'ACTIVE'", dates) != 0;
            Suggestion suggestion = active ? null : suggest(day);
            if (suggestion == null || suggestion.topicId() != topicId) return "The suggestion changed. Review the current turn.";
            jdbc.update("""
                    INSERT INTO game_turns(day, topic_id, state, small)
                    VALUES (:day, :topic, :state, :small)
                    """, Map.of("day", day.toString(), "topic", topicId, "small", small,
                    "state", action == Action.START ? "ACTIVE" : "SKIPPED"));
            return action == Action.SKIP ? "Skipped for this day." : "Turn started.";
        }
        if (count("SELECT count(*) FROM game_turns WHERE day = :day AND topic_id = :topic AND state = 'ACTIVE'", turn) == 0) {
            return "This turn has changed. Review the current day.";
        }
        if (action == Action.COUNTDOWN) {
            logEntry(day, topicId, false);
            return "Countdown ready.";
        }
        if (action == Action.DONE || action == Action.PROGRESS) {
            logEntry(day, topicId, action == Action.DONE);
        }
        jdbc.update("UPDATE game_turns SET state = :state WHERE day = :day AND topic_id = :topic",
                Map.of("day", day.toString(), "topic", topicId, "state", action.name()));
        return switch (action) {
            case DONE -> "Marked done. Here is your next move.";
            case PROGRESS -> "Progress logged. Here is your next move.";
            default -> "Obstacle logged for this turn. Here is your next move.";
        };
    }

    private Suggestion suggest(LocalDate day) {
        Map<String, Object> params = new HashMap<>(dayParams(day));
        params.put("profile", profiles.getActiveProfileId().orElse(-1L));
        return jdbc.query("""
                WITH candidates AS (
                SELECT t.id, t.name, t.weight, c.name AS category,
                       CASE WHEN EXISTS (SELECT 1 FROM entries e WHERE e.topic_id = t.id
                           AND e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                           AND e.status IN (0, 2)) THEN 0
                           WHEN t.prediction_date_millis_ymd < :end THEN 1 ELSE 2 END AS priority
                FROM topics t
                JOIN categories c ON c.id = t.category_id
                WHERE c.is_archived = 0 AND t.weight >= 0
                AND (t.end_date_millis_ymd IS NULL OR t.end_date_millis_ymd >= :start)
                AND (:profile = -1 OR EXISTS (SELECT 1 FROM category_profile_categories p
                    WHERE p.profile_id = :profile AND p.category_id = c.id))
                AND NOT EXISTS (SELECT 1 FROM game_turns g WHERE g.day = :day AND g.topic_id = t.id)
                AND NOT EXISTS (SELECT 1 FROM entries e WHERE e.topic_id = t.id
                    AND e.date_millis_ymd >= :start AND e.date_millis_ymd < :end AND e.status = 1)
                )
                SELECT * FROM candidates
                WHERE priority < 2 OR weight > 0
                ORDER BY priority, weight DESC, name COLLATE NOCASE, id
                LIMIT 1
                """, params, (row, n) -> new Suggestion(row.getLong("id"), row.getString("name"),
                row.getString("category"), row.getInt("weight"), switch (row.getInt("priority")) {
                    case 0 -> "Has an open entry for this day";
                    case 1 -> "Prediction is due";
                    default -> "Prioritized by topic weight";
                })).stream().findFirst().orElse(null);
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
