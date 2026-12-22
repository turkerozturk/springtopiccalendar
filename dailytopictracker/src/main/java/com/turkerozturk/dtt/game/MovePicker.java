package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.game.MovePlan.Energy;
import com.turkerozturk.dtt.game.MovePlan.Place;
import com.turkerozturk.dtt.game.MovePlan.Purpose;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Re-evaluate on every request, including Start. Cycling is read-only. */
public final class MovePicker {
    private MovePicker() {}

    public record Preferences(Integer minutes, Energy capacity, Place where, Integer pick) {
        public Preferences {
            if (minutes == null) minutes = 0;
            if (capacity == null) capacity = Energy.ANY;
            if (where == null) where = Place.ANY;
            if (pick == null) pick = 0;
            if (minutes < 0 || minutes > 1440 || pick < 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid time or suggestion index.");
            }
        }

        boolean fits(MovePlan plan, LocalTime now) {
            return (minutes == 0 || plan.minimum() <= minutes)
                    && (capacity == Energy.ANY || plan.energy().ordinal() <= capacity.ordinal())
                    && (where == Place.ANY || plan.place() == Place.ANY || plan.place() == where)
                    && plan.availableAt(now);
        }

        // When there is a constraint, prefer a known fit. Unknown hints stay eligible.
        int uncertainty(MovePlan plan) {
            int n = 0;
            if (minutes > 0 && plan.minimum() == 0) n++;
            if (capacity != Energy.ANY && plan.energy() == Energy.ANY) n++;
            if (where != Place.ANY && plan.place() == Place.ANY) n++;
            return n;
        }
    }

    public record Choice(long topicId, String name, String category, int weight, MovePlan plan, int priority,
                         String state) {
        boolean candidate() {
            if (plan.purpose().logOnly()) return false;
            if (priority < 3) return true;
            if (plan.purpose().scheduledOnly()) return false;
            return weight > 0 || plan.purpose() != Purpose.GENERAL;
        }

        public String reason() {
            return switch (priority) {
                case 0 -> "You left a next step";
                case 1 -> "Open entry on this date";
                case 2 -> "Prediction is due";
                default -> weight > 0 ? "Prioritized by topic weight" : "Available task";
            };
        }

        public String instruction(boolean small) {
            if (small) return "Take just the first two minutes. " + (plan.nextStep().isEmpty()
                    ? "Get what you need ready for " + name + "." : plan.nextStep());
            if (!plan.nextStep().isEmpty()) return plan.nextStep();
            return switch (plan.purpose()) {
                case CHECK -> "Check it off when ready. No timer needed.";
                case HABIT -> "Do one repetition of this habit.";
                case MAINTENANCE -> "Check what needs attention and take care of one item.";
                case MEASUREMENT -> "Take a reading and record it in the entry.";
                case WAITING -> "Check whether the result has arrived.";
                default -> "What is one concrete step you can take now?";
            };
        }
    }

    public record Options(Choice suggestion, int total, int index, List<Choice> resume) {
        static Options empty() { return new Options(null, 0, 0, List.of()); }
    }

    static Options find(NamedParameterJdbcTemplate db, Map<String, Object> params, Preferences prefs, LocalTime now) {
        var rows = db.query("""
                SELECT t.id, t.name, t.weight, c.name AS category, g.state,
                       CASE WHEN t.next_step <> '' THEN 0
                            WHEN EXISTS (SELECT 1 FROM entries e WHERE e.topic_id = t.id
                                AND e.date_millis_ymd >= :start AND e.date_millis_ymd < :end
                                AND e.status IN (0, 2)) THEN 1
                            WHEN t.prediction_date_millis_ymd < :end THEN 2 ELSE 3 END AS priority,
                """ + TopicMoves.COLUMNS + """
                FROM topics t JOIN categories c ON c.id=t.category_id
                LEFT JOIN game_turns g ON g.topic_id=t.id AND g.day=:day
                WHERE c.is_archived=0 AND t.weight>=0 AND length(trim(t.name))>0
                  AND (t.end_date_millis_ymd IS NULL OR t.end_date_millis_ymd >= :start)
                  AND (:profile = -1 OR EXISTS (SELECT 1 FROM category_profile_categories p
                       WHERE p.profile_id=:profile AND p.category_id=c.id))
                  AND (g.state IS NULL OR (g.state IN ('PROGRESS','STUCK') AND t.next_step<>''))
                  AND NOT EXISTS (SELECT 1 FROM entries e WHERE e.topic_id=t.id
                       AND e.date_millis_ymd>=:start AND e.date_millis_ymd<:end AND e.status=1)
                """, params, (row, i) -> new Choice(row.getLong("id"), row.getString("name"),
                row.getString("category"), row.getInt("weight"), MovePlan.read(row), row.getInt("priority"),
                row.getString("state")));

        var eligible = rows.stream().filter(Choice::candidate).filter(c -> prefs.fits(c.plan(), now)).toList();
        var resume = eligible.stream().filter(c -> c.priority() == 0)
                .sorted(Comparator.comparingLong((Choice c) -> c.plan().moveRevision()).reversed()
                        .thenComparingLong(Choice::topicId)).toList();
        var suggestions = eligible.stream().filter(c -> c.state() == null)
                .sorted(Comparator.comparingInt((Choice c) -> prefs.uncertainty(c.plan()))
                        .thenComparingInt(Choice::priority)
                        .thenComparing(c -> prefs.minutes() > 0 && c.plan().usualMinutes() != null
                                && c.plan().usualMinutes() > prefs.minutes())
                        .thenComparing(Choice::weight, Comparator.reverseOrder())
                        .thenComparing(Choice::name, String.CASE_INSENSITIVE_ORDER).thenComparingLong(Choice::topicId))
                .toList();
        int index = suggestions.isEmpty() ? 0 : prefs.pick() % suggestions.size();
        return new Options(suggestions.isEmpty() ? null : suggestions.get(index), suggestions.size(), index, resume);
    }
}
