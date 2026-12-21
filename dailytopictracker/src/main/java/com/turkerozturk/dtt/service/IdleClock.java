package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class IdleClock {
    private final JdbcTemplate jdbc;
    private final TimerDaySettings days;

    public record Target(long id, String name) {}
    public record State(Long since, long serverNow, Long nextBoundary, Target lastTarget) {}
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

    public void remember(Long topicId) {
        jdbc.update("UPDATE idle_clock SET last_topic_id = ? WHERE id = 1", topicId);
    }

    public boolean isLastTarget(long topicId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM idle_clock c JOIN topics t ON t.id = c.last_topic_id
                              WHERE c.id = 1 AND t.id = ?)
                """, Boolean.class, topicId));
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
