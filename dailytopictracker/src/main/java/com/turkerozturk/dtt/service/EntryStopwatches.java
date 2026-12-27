package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;

import java.time.LocalTime;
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
    private final TimerDaySettings days;

    public record Running(String runId, long entryId, long topicId, String topicName, long startedAt, boolean keepIdle, boolean parallel) {}
    public record Stopped(Long entryId, Long durationSeconds, long durationCount) {}

    public List<Running> running() {
        return db.query("""
                SELECT s.run_id, s.entry_id, s.topic_id, s.started_at, t.name, s.keep_idle, s.parallel
                FROM entry_stopwatches s JOIN entries e ON e.id = s.entry_id
                JOIN topics t ON t.id = s.topic_id ORDER BY s.started_at, s.entry_id
                """, (rs, row) -> new Running(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getString(5), rs.getLong(4), rs.getBoolean(6), rs.getBoolean(7)));
    }

    @Transactional
    public long reserveCountdown(UUID runId, int seconds, Long entryId) {
        return reserveCountdown(runId, seconds, entryId, false);
    }

    @Transactional
    public long reserveCountdown(UUID runId, int seconds, Long entryId, boolean keepIdle) {
        long now = System.currentTimeMillis();
        long deadline = now + seconds * 1000L;
        int saved = db.update("""
                INSERT INTO countdown_reservation(id, run_id, expires_at, entry_id, keep_idle)
                SELECT 1, ?, ?, ?, ? WHERE NOT EXISTS (
                    SELECT 1 FROM entry_stopwatches WHERE parallel=0 OR entry_id=?
                )
                AND (? IS NULL OR EXISTS (SELECT 1 FROM entries WHERE id = ?))
                ON CONFLICT(id) DO UPDATE SET run_id = excluded.run_id, expires_at = excluded.expires_at, entry_id = excluded.entry_id,
                   keep_idle = excluded.keep_idle
                WHERE countdown_reservation.expires_at <= ? OR
                      (countdown_reservation.run_id = excluded.run_id AND countdown_reservation.keep_idle = excluded.keep_idle)
                """, runId.toString(), deadline, entryId, keepIdle, entryId, entryId, entryId, now);
        if (saved == 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "A timer is already running.");
        return deadline;
    }

    public void releaseCountdown(UUID runId) {
        db.update("DELETE FROM countdown_reservation WHERE run_id = ?", runId.toString());
    }

    @Transactional
    public Running start(long entryId, UUID runId, LocalTime cutoff) {
        return start(entryId, runId, cutoff, false);
    }

    @Transactional
    public Running start(long entryId, UUID runId, LocalTime cutoff, boolean keepIdle) {
        return start(entryId, runId, cutoff, keepIdle, false);
    }

    @Transactional
    public Running start(long entryId, UUID runId, LocalTime cutoff, boolean keepIdle, boolean parallel) {
        return startAt(entryId, runId, cutoff, keepIdle || parallel, parallel, System.currentTimeMillis());
    }

    Running startAt(long entryId, UUID runId, LocalTime cutoff, boolean keepIdle, boolean parallel, long start) {
        // The first statement is a write so concurrent starts and countdown reservations serialize in SQLite.
        db.update("""
                INSERT INTO entry_stopwatches(run_id, entry_id, topic_id, started_at, credited_at, day_boundary, keep_idle, parallel)
                SELECT ?, e.id, e.topic_id, ?, ?, ?, ?, ? FROM entries e WHERE e.id = ?
                  AND NOT EXISTS (SELECT 1 FROM countdown_reservation WHERE expires_at > ?
                                  AND (?=0 OR entry_id=e.id))
                ON CONFLICT DO NOTHING
                """, runId.toString(), start, start, cutoff.toString(), keepIdle, parallel, entryId, System.currentTimeMillis(), parallel);
        return running().stream().filter(timer -> timer.entryId() == entryId && timer.keepIdle() == keepIdle
                        && timer.parallel() == parallel).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT,
                        "A countdown or another stopwatch for this topic is active, or the entry was removed."));
    }

    @Transactional
    public Stopped stop(UUID runId) {
        return stopAt(runId, System.currentTimeMillis());
    }

    Stopped stopAt(UUID runId, long now) {
        // Serialize stop with checkpoints and a simultaneous stop from another device.
        db.update("UPDATE entry_stopwatches SET credited_at=credited_at WHERE run_id=?", runId.toString());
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

    private record Pending(String run, long entry, long start, long through, String cutoff, boolean parallel) {}

    private void credit(long now, String runId) {
        // Parallel runs are credited once at stop. A disconnected phone may have
        // already stopped the run at an earlier instant than this checkpoint.
        var pending = db.query("""
                SELECT run_id,entry_id,started_at,credited_at,day_boundary,parallel FROM entry_stopwatches
                WHERE (keep_idle=0 OR (parallel=1 AND run_id=?)) AND (? IS NULL OR run_id=?) AND credited_at<=?
                """, (rs, i) -> new Pending(rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getString(5), rs.getBoolean(6)),
                runId, runId, runId, now - 1000);
        if (pending.isEmpty()) return;
        var current = days.current();
        for (var timer : pending) {
            var cutoff = timer.cutoff() == null ? current.cutoff() : LocalTime.parse(timer.cutoff());
            long seconds = (now - timer.through()) / 1000;
            long end = timer.through() + seconds * 1000;
            // Claim the checkpoint before crediting it so concurrent stop/checkpoint calls cannot duplicate time.
            if (db.update("UPDATE entry_stopwatches SET credited_at=?, day_boundary=? WHERE run_id=? AND credited_at=?",
                    end, cutoff.toString(), timer.run(), timer.through()) != 1) continue;
            credits.credit(timer.entry(), timer.start(), List.of(new EntryTimeCredits.Interval(timer.through(), end, timer.parallel())),
                    seconds, timer.run(), new DayBoundary(current.zone(), cutoff));
        }
    }
}
