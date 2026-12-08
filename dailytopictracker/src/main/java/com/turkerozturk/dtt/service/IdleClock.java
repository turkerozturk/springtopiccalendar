package com.turkerozturk.dtt.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class IdleClock {
    private final JdbcTemplate jdbc;

    public record State(Long since, long serverNow) {}
    public record Claim(long since, long through) {}

    public State state() {
        long now = System.currentTimeMillis();
        return jdbc.queryForObject("""
                SELECT CASE WHEN idle_since <= ? AND NOT EXISTS(SELECT 1 FROM entry_stopwatches)
                       THEN idle_since END AS idle_since
                FROM idle_clock WHERE id = 1
                """, (rs, i) -> new State(rs.getObject(1) == null ? null : rs.getLong(1), now), now);
    }

    // Claim the exact interval the user saw. Called inside the same transaction as the entry write.
    public long claim(Claim claim) {
        long now = System.currentTimeMillis();
        if (claim.since() < 0 || claim.through() < claim.since() || claim.through() > now || claim.through() - claim.since() < 1000
                || (claim.through() - claim.since()) % 1000 != 0
                || jdbc.update("""
                        UPDATE idle_clock SET idle_since = ?
                        WHERE id = 1 AND idle_since = ? AND NOT EXISTS (SELECT 1 FROM entry_stopwatches)
                        """, claim.through(), claim.since()) != 1) {
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "Idle time has changed.");
        }
        return (claim.through() - claim.since()) / 1000;
    }
}
