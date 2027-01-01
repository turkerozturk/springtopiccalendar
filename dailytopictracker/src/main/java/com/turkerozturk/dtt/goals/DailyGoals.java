package com.turkerozturk.dtt.goals;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.goals.DailyGoal.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DailyGoals {
    private final JdbcTemplate db;
    private final AppTimeZoneProvider clock;
    private final ObjectMapper json;

    public record Choice(long id, String name) {}
    public record Report(List<Progress> goals, List<DailyGoal> inactive) {
        public long earned() { return goals.stream().filter(Progress::earned).count(); }
        public long points() { return goals.stream().filter(Progress::earned).mapToLong(p -> p.goal().points()).sum(); }
        public long over() { return goals.stream().filter(p -> p.state() == State.OVER).count(); }
    }

    public LocalDate today() { return LocalDate.now(clock.getZoneId()); }

    public List<Choice> topics() {
        return db.query("""
                SELECT t.id, coalesce(t.name, '') || ' \u00b7 ' || c.name || ' (#' || t.id || ')'
                FROM topics t JOIN categories c ON c.id=t.category_id
                ORDER BY t.name COLLATE NOCASE, c.name COLLATE NOCASE, t.id
                """, (row, i) -> new Choice(row.getLong(1), row.getString(2)));
    }

    private String encode(List<String> tags) {
        try { return json.writeValueAsString(tags); }
        catch (JsonProcessingException invalid) { throw new IllegalStateException(invalid); }
    }

    private DailyGoal read(ResultSet row) throws SQLException {
        try {
            long target = row.getLong("target_id");
            Long targetId = row.wasNull() ? null : target;
            return new DailyGoal(row.getLong("id"), row.getString("name"), Scope.valueOf(row.getString("scope")),
                    targetId, List.of(json.readValue(row.getString("tags"), String[].class)),
                    Rule.valueOf(row.getString("rule")), (Integer) row.getObject("done"), (Integer) row.getObject("minutes"),
                    (Integer) row.getObject("additions"), row.getInt("points"), row.getString("badge"),
                    date(row.getString("starts")), date(row.getString("ends")));
        } catch (JsonProcessingException invalid) {
            throw new SQLException("Cannot read goal tags", invalid);
        }
    }

    private static LocalDate date(String value) { return value == null ? null : LocalDate.parse(value); }
    private static String iso(LocalDate date) { return date == null ? null : date.toString(); }

    /** Definitions only. The phone evaluates them against its local journal, including pending edits. */
    @Transactional(readOnly = true)
    public List<DailyGoal> definitions() {
        return db.query("SELECT * FROM daily_goals WHERE is_period=0 ORDER BY id", (row, i) -> read(row));
    }

    public DailyGoal find(long id) {
        return find(id, false);
    }

    public DailyGoal find(long id, boolean period) {
        return db.query("SELECT * FROM daily_goals WHERE id=? AND is_period=?", (row, i) -> read(row), id, period)
                .stream().findFirst().orElseThrow(DailyGoals::missing);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Goal not found.");
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    @Transactional
    public long save(DailyGoal goal) {
        return save(goal, false);
    }

    @Transactional
    public long save(DailyGoal goal, boolean period) {
        require(!period || goal.starts() != null && goal.ends() != null, "Choose both dates for a period goal.");
        var name = goal.name().strip();
        var badge = goal.badge().strip();
        require(!name.isEmpty() && name.length() <= 100, "Enter a goal name of up to 100 characters.");
        require(goal.points() >= 0 && goal.points() <= 9999 && badge.length() <= 40, "Check the points and badge.");
        require(goal.starts() == null || goal.starts().getYear() >= 1 && goal.starts().getYear() <= 9999, "Check the start date.");
        require(goal.ends() == null || goal.ends().getYear() >= 1 && goal.ends().getYear() <= 9999, "Check the end date.");
        require(goal.starts() == null || goal.ends() == null || !goal.ends().isBefore(goal.starts()),
                "The end date must be on or after the start date.");
        require(goal.done() != null || goal.minutes() != null || goal.additions() != null, "Enter at least one threshold.");
        for (Integer n : new Integer[]{goal.done(), goal.minutes(), goal.additions()}) {
            require(n == null || n >= (goal.limited() ? 0 : 1), "Only upper limits can be zero. Leave unused fields empty.");
        }

        boolean byTag = goal.scope() == Scope.TAGS;
        var tags = byTag ? goal.tags().stream().distinct().toList() : List.<String>of();
        var target = byTag ? null : goal.target();
        if (byTag) {
            require(!tags.isEmpty() && Boolean.TRUE.equals(db.queryForObject("""
                    SELECT NOT EXISTS (SELECT 1 FROM json_each(?) x
                        WHERE NOT EXISTS (SELECT 1 FROM topic_tags tt WHERE tt.tag=x.value))
                    """, Boolean.class, encode(tags))), "Choose one or more existing tags. Remove any missing tags.");
        } else {
            String sql = switch (goal.scope()) {
                case TOPIC -> "SELECT EXISTS(SELECT 1 FROM topics WHERE id=?)";
                case CATEGORY -> "SELECT EXISTS(SELECT 1 FROM categories WHERE id=?)";
                case GROUP -> "SELECT EXISTS(SELECT 1 FROM category_groups WHERE id=?)";
                default -> throw new IllegalStateException();
            };
            require(target != null && Boolean.TRUE.equals(db.queryForObject(sql, Boolean.class, target)),
                    "Choose an existing topic, category or category group.");
        }

        var saved = db.queryForList(goal.id() == null ? """
                INSERT INTO daily_goals(name,scope,target_id,tags,rule,done,minutes,additions,points,badge,starts,ends,id,is_period)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?) RETURNING id
                """ : """
                UPDATE daily_goals SET name=?,scope=?,target_id=?,tags=?,rule=?,done=?,minutes=?,additions=?,
                       points=?,badge=?,starts=?,ends=? WHERE id=? AND is_period=? RETURNING id
                """, Long.class, name, goal.scope().name(), target, encode(tags), goal.rule().name(), goal.done(),
                goal.minutes(), goal.additions(), goal.points(), badge, iso(goal.starts()), iso(goal.ends()), goal.id(), period);
        return saved.stream().findFirst().orElseThrow(DailyGoals::missing);
    }

    public void delete(long id) {
        delete(id, false);
    }

    public void delete(long id, boolean period) {
        if (db.update("DELETE FROM daily_goals WHERE id=? AND is_period=?", id, period) != 1) throw missing();
    }

    // Match each (goal, topic) once, including topics with no entries. Filters in a tracker must
    // never change a shared total or hide a limit reached by a different topic on another page.
    private static final String MEMBERS = """
            WITH active AS (SELECT * FROM daily_goals WHERE is_period=? AND (starts IS NULL OR starts <= ?)
                            AND (ends IS NULL OR ends >= ?))
            SELECT g.id,t.id FROM active g JOIN topics t ON g.target_id=t.id WHERE g.scope='TOPIC'
            UNION
            SELECT g.id,t.id FROM active g JOIN topics t ON g.target_id=t.category_id WHERE g.scope='CATEGORY'
            UNION
            SELECT g.id,t.id FROM active g JOIN categories c ON g.target_id=c.category_group_number
                JOIN topics t ON t.category_id=c.id WHERE g.scope='GROUP'
            UNION
            SELECT g.id,tt.topic_id FROM active g JOIN json_each(g.tags) v
                JOIN topic_tags tt ON tt.tag=v.value WHERE g.scope='TAGS'
            """;

    record Selection(List<DailyGoal> active, List<DailyGoal> inactive, Map<Long,String> labels,
                     Map<Long,List<Long>> members) {
        String dailyLabel(DailyGoal goal) {
            String label = labels.get(goal.id());
            return switch (goal.scope()) {
                case TAGS -> "Any tag \u00b7 " + String.join(" / ", goal.tags());
                case TOPIC -> label == null ? "Missing topic" : "Topic \u00b7 " + label;
                case CATEGORY -> label == null ? "Missing category" : "Category \u00b7 " + label;
                case GROUP -> label == null ? "Missing category group" : "Category group \u00b7 " + label;
            };
        }
    }

    Selection select(LocalDate from, LocalDate through, boolean period) {
        var active = new ArrayList<DailyGoal>();
        var inactive = new ArrayList<DailyGoal>();
        var labels = new HashMap<Long, String>();
        db.query("""
                SELECT g.*, coalesce(t.name,c.name,cg.name) AS label FROM daily_goals g
                LEFT JOIN topics t ON g.scope='TOPIC' AND g.target_id=t.id
                LEFT JOIN categories c ON g.scope='CATEGORY' AND g.target_id=c.id
                LEFT JOIN category_groups cg ON g.scope='GROUP' AND g.target_id=cg.id
                WHERE g.is_period=? ORDER BY g.id
                """, (RowCallbackHandler) row -> {
            var goal = read(row);
            if ((goal.starts() != null && goal.starts().isAfter(through))
                    || (goal.ends() != null && goal.ends().isBefore(from))) { inactive.add(goal); return; }
            active.add(goal);
            labels.put(goal.id(), row.getString("label"));
        }, period);
        if (active.isEmpty()) return new Selection(active, inactive, labels, Map.of());

        Map<Long, List<Long>> members = new HashMap<>();
        db.query(MEMBERS, (RowCallbackHandler) row ->
                members.computeIfAbsent(row.getLong(1), key -> new ArrayList<>()).add(row.getLong(2)),
                period, iso(through), iso(from));
        return new Selection(active, inactive, labels, members);
    }

    @Transactional(readOnly = true)
    public Report report(LocalDate day, LocalDate today) {
        var selection = select(day, day, false);
        if (selection.active().isEmpty()) return new Report(List.of(), selection.inactive());

        // Entries already carry their assigned local day, including backdated timer credits.
        var zone = clock.getZoneId();
        Map<Long, List<Entry>> byTopic = new HashMap<>();
        db.query("""
                SELECT e.topic_id,e.id,t.name,e.status,e.duration_seconds,e.duration_count
                FROM entries e JOIN topics t ON t.id=e.topic_id
                WHERE e.date_millis_ymd >= ? AND e.date_millis_ymd < ? ORDER BY e.id
                """, (RowCallbackHandler) r -> byTopic.computeIfAbsent(r.getLong(1), k -> new ArrayList<>())
                .add(new Entry(r.getLong(2), r.getString(3), r.getInt(4) == 1, r.getLong(5), r.getLong(6))),
                day.atStartOfDay(zone).toInstant().toEpochMilli(), day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());

        var goals = new ArrayList<Progress>();
        for (var goal : selection.active()) {
            var ids = selection.members().getOrDefault(goal.id(), List.of());
            var entries = ids.stream().flatMap(id -> byTopic.getOrDefault(id, List.of()).stream()).toList();
            goals.add(goal.evaluate(day, today, !byTopic.isEmpty(), selection.dailyLabel(goal), ids, entries));
        }
        return new Report(goals, selection.inactive());
    }
}
