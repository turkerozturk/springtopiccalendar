package com.turkerozturk.dtt.service;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class EntryStopwatches {
    private final JdbcTemplate db;
    private final EntryTimeCredits credits;

    public record Running(String runId, long entryId, long topicId, String topicName, long startedAt) {}
    public record Stopped(Long entryId, Long durationSeconds, long durationCount) {}

    public List<Running> running() {
        return db.query("""
                SELECT s.run_id, s.entry_id, s.topic_id, s.started_at, t.name
                FROM entry_stopwatches s JOIN entries e ON e.id = s.entry_id
                JOIN topics t ON t.id = s.topic_id ORDER BY s.started_at, s.entry_id
                """, (rs, row) -> new Running(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(5), rs.getLong(4)));
    }

    @Transactional
    public long reserveCountdown(UUID runId, int seconds, Long entryId) {
        long now = System.currentTimeMillis();
        long deadline = now + seconds * 1000L;
        int saved = db.update("""
                INSERT INTO countdown_reservation(id, run_id, expires_at, entry_id)
                SELECT 1, ?, ?, ? WHERE NOT EXISTS (SELECT 1 FROM entry_stopwatches)
                AND (? IS NULL OR EXISTS (SELECT 1 FROM entries WHERE id = ?))
                ON CONFLICT(id) DO UPDATE SET run_id = excluded.run_id, expires_at = excluded.expires_at, entry_id = excluded.entry_id
                WHERE countdown_reservation.expires_at <= ? OR countdown_reservation.run_id = excluded.run_id
                """, runId.toString(), deadline, entryId, entryId, entryId, now);
        if (saved == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "A timer is already running.");
        return deadline;
    }

    public void releaseCountdown(UUID runId) {
        db.update("DELETE FROM countdown_reservation WHERE run_id = ?", runId.toString());
    }

    @Transactional
    public Running start(long entryId, UUID runId) {
        long now = System.currentTimeMillis();
        // The first statement is a write so concurrent starts and countdown reservations serialize in SQLite.
        db.update("""
                INSERT INTO entry_stopwatches(run_id, entry_id, topic_id, started_at, credited_at)
                SELECT ?, e.id, e.topic_id, ?, ? FROM entries e WHERE e.id = ?
                  AND NOT EXISTS (SELECT 1 FROM countdown_reservation WHERE expires_at > ?)
                ON CONFLICT DO NOTHING
                """, runId.toString(), now, now, entryId, now);
        return running().stream().filter(timer -> timer.entryId() == entryId).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "A countdown or another stopwatch for this topic is active, or the entry was removed."));
    }

    @Transactional
    public Stopped stop(UUID runId) {
        long now = System.currentTimeMillis();
        credit(now, runId.toString());
        var totals = db.query("""
                SELECT e.id, e.duration_seconds, e.duration_count FROM entries e JOIN entry_stopwatches s ON s.entry_id = e.id
                WHERE s.run_id = ?
                """, (rs, row) -> new Stopped(rs.getLong(1), rs.getObject(2) == null ? null : rs.getLong(2), rs.getLong(3)), runId.toString());
        db.update("DELETE FROM entry_stopwatches WHERE run_id = ?", runId.toString());
        return totals.isEmpty() ? new Stopped(null, null, 0) : totals.get(0);
    }

    @Scheduled(fixedDelay = 60_000)
    @Transactional
    public void checkpoint() {
        credit(System.currentTimeMillis(), null);
    }

    private record Pending(String run, long entry, long start, long through) {}

    private void credit(long now, String runId) {
        var pending = db.query("""
                SELECT run_id,entry_id,started_at,credited_at FROM entry_stopwatches
                WHERE (? IS NULL OR run_id=?) AND credited_at<=?
                """, (rs, i) -> new Pending(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4)),
                runId, runId, now - 1000);
        for (var timer : pending) {
            long seconds = (now - timer.through()) / 1000;
            long end = timer.through() + seconds * 1000;
            // Claim the checkpoint before crediting it so concurrent stop/checkpoint calls cannot duplicate time.
            if (db.update("UPDATE entry_stopwatches SET credited_at=? WHERE run_id=? AND credited_at=?",
                    end, timer.run(), timer.through()) != 1) continue;
            credits.credit(timer.entry(), timer.start(), List.of(new EntryTimeCredits.Interval(timer.through(), end)),
                    seconds, timer.run());
        }
    }
}
