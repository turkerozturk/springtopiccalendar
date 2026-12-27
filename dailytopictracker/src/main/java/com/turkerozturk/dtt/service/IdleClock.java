package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class IdleClock {
    private final JdbcTemplate jdbc;
    private final TimerDaySettings days;

    public record Target(long id, String name) {}
    public record State(Long since, long serverNow, Long nextBoundary, Target lastTarget) {}
    public record Snapshot(Long since, long now, long recordedUntil, String zone) {
        public boolean available() { return since != null && since >= recordedUntil; }
    }

    // A hand-off carries an instant. Do not expose the last topic (or any entry data) to peers.
    @Transactional(readOnly = true)
    public Snapshot snapshot() {
        var state = state();
        long recorded = jdbc.queryForObject("""
                SELECT coalesce(max(ended_at), 0) FROM entry_time_intervals WHERE parallel=0 AND started_at < ?
                """, Long.class, state.serverNow());
        return new Snapshot(state.since(), state.serverNow(), recorded, days.current().zone().getId());
    }

    // Recover only if the web clock actually includes recorded time, never undo a later reset.
    @Transactional
    public Snapshot resume(long expected, long end) {
        if (end <= expected || jdbc.update("""
                UPDATE idle_clock SET idle_since=idle_since WHERE id=1 AND idle_since=?
                """, expected) != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        var current = snapshot();
        if (current.since() == null || end != current.recordedUntil() || end > current.now())
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        return adopt(expected, end);
    }

    // Compare both clocks against the persisted intervals under the same write lock.
    @Transactional
    public Snapshot adopt(long expected, long incoming) {
        long now = System.currentTimeMillis();
        if (incoming <= 0 || incoming > now) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (jdbc.update("""
                UPDATE idle_clock SET idle_since = ?
                WHERE id = 1 AND idle_since = ? AND idle_since <= ?
                  AND NOT EXISTS (SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0)
                  AND NOT EXISTS (SELECT 1 FROM countdown_reservation WHERE keep_idle = 0 AND expires_at > ?)
                  AND NOT EXISTS (SELECT 1 FROM entry_time_intervals WHERE parallel=0 AND started_at < ? AND ended_at > ?)
                """, incoming, expected, now, now, now, incoming) != 1) {
            if (incoming < snapshot().recordedUntil()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        var next = snapshot();
        if (!next.available()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        return next;
    }

    public record Claim(long since, long through) {}

    public State state() {
        long now = System.currentTimeMillis();
        var period = days.current();
        return jdbc.queryForObject("""
                SELECT CASE WHEN idle_since <= ? AND NOT EXISTS(SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0)
                       THEN idle_since END AS idle_since, t.id, t.name
                FROM idle_clock c LEFT JOIN topics t ON t.id = c.last_topic_id WHERE c.id = 1
                """, (rs, i) -> {
            Long since = rs.getObject(1) == null ? null : rs.getLong(1);
            var target = rs.getObject(2) == null ? null : new Target(rs.getLong(2), rs.getString(3));
            return new State(since, now, since == null ? null : period.start(period.date(since).plusDays(1)), target);
        }, now);
    }

    // Discard only the interval the user saw. A stale tab cannot reset a newer clock.
    @Transactional
    public State reset(long since) {
        long now = System.currentTimeMillis();
        if (jdbc.update("""
                UPDATE idle_clock SET idle_since = ?
                WHERE id = 1 AND idle_since = ? AND idle_since < ?
                  AND NOT EXISTS (SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0)
                """, now, since, now) != 1) throw new ResponseStatusException(HttpStatus.CONFLICT);
        return state();
    }

    public void remember(Long topicId) {
        jdbc.update("UPDATE idle_clock SET last_topic_id = ? WHERE id = 1", topicId);
    }

    public boolean isLastTarget(long topicId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM idle_clock c JOIN topics t ON t.id = c.last_topic_id
                              WHERE c.id = 1 AND t.id = ?)
                """, Boolean.class, topicId));
    }

    // Reserve the write before reading the gap. This and the entry update must commit together.
    @Transactional(propagation = Propagation.MANDATORY)
    public TimerDaySettings.DayBoundary claimGap(LocalDate date, long start, long end) {
        if (date == null || date.getYear() < 1 || date.getYear() > 9999 || end > System.currentTimeMillis()
                || end <= start || end - start < 1000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at least one elapsed second.");
        }
        int reserved = jdbc.update("""
                UPDATE idle_clock SET idle_since = idle_since
                WHERE id = 1 AND NOT EXISTS (
                    SELECT 1 FROM entry_time_intervals WHERE started_at < ? AND ended_at > ?
                ) AND NOT EXISTS (
                    SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0 AND credited_at < ?
                )
                """, end, start, end);
        if (reserved != 1) throw new ResponseStatusException(HttpStatus.CONFLICT,
                "This time overlaps another entry or a running stopwatch. Refresh the report.");
        var period = days.current();
        if (start < period.start(date) || end > period.start(date.plusDays(1))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an interval inside the report day.");
        }

        consume(start, end);
        return period;
    }

    // The mobile receipt and interval share the SQLite writer lock. Do not advance on
    // retries, conflicts or a failed entry update. A late interval can only fill a gap.
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean creditMobile(long start, long end, boolean checkOverlap) {
        long now = System.currentTimeMillis();
        if (end > now + 10_000) throw new ResponseStatusException(HttpStatus.CONFLICT);
        if (checkOverlap && Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_time_intervals WHERE parallel=0 AND started_at < ? AND ended_at > ?)
                """, Boolean.class, end, start))) return false;
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_stopwatches WHERE keep_idle=0 AND credited_at < ?)
                    OR EXISTS(SELECT 1 FROM countdown_reservation WHERE keep_idle=0 AND expires_at > ?)
                """, Boolean.class, end, now))) throw new ResponseStatusException(HttpStatus.LOCKED);
        consume(start, end);
        return true;
    }

    private void consume(long start, long end) {
        // Retire the original IDs so that an older history page cannot assign the interval a second time.
        var pending = jdbc.query("""
                DELETE FROM idle_time_history WHERE assigned_at IS NULL AND started_at < ? AND ended_at > ?
                RETURNING started_at,ended_at
                """, (rs, i) -> new Claim(rs.getLong(1), rs.getLong(2)), end, start);
        for (var old : pending) {
            keepPending(old.since(), start);
            keepPending(end, old.through());
        }

        // While a counted stopwatch runs idle_since is stale. Its previous interval is already in history.
        var live = jdbc.queryForList("""
                SELECT idle_since FROM idle_clock WHERE id=1 AND idle_since < ?
                AND NOT EXISTS (SELECT 1 FROM entry_stopwatches WHERE keep_idle=0)
                """, Long.class, end);
        if (!live.isEmpty()) {
            keepPending(live.get(0), start);
            jdbc.update("UPDATE idle_clock SET idle_since=? WHERE id=1", end);
        }
    }

    private void keepPending(long from, long until) {
        if (until - from >= 1000) {
            jdbc.update("INSERT INTO idle_time_history(started_at,ended_at) VALUES (?,?)", from, until);
        }
    }

    // Claim the exact interval the user saw. Called inside the same transaction as the entry write.
    public long claim(Claim claim) {
        long now = System.currentTimeMillis();
        if (claim.since() < 0 || claim.through() < claim.since() || claim.through() > now || claim.through() - claim.since() < 1000
                || (claim.through() - claim.since()) % 1000 != 0
                || jdbc.update("""
                        UPDATE idle_clock SET idle_since = ?
                        WHERE id = 1 AND idle_since = ? AND NOT EXISTS (SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0)
                        """, claim.through(), claim.since()) != 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Idle time has changed.");
        }
        return (claim.through() - claim.since()) / 1000;
    }
}
