package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.helper.TimerDaySettings.DayBoundary;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import static org.springframework.http.HttpStatus.*;

/** Phones and browsers operate on exactly the same active runs. */
@Service
@RequiredArgsConstructor
public class SharedStopwatches {
    private final JdbcTemplate db;
    private final EntryStopwatches timers;
    private final EntryTimeCredits credits;
    private final TimerDaySettings days;

    public record State(String zone, String cutoff, long now, List<EntryStopwatches.Running> running,
                        boolean alreadyStopped) {}
    public record Command(UUID runId, long topicId, long startedAt, Long stoppedAt, boolean create,
                          boolean keepIdle, boolean parallel, String zone, String cutoff, long now) {}

    @Transactional(readOnly = true)
    public State list(String database) {
        if (!database.equals(db.queryForObject("SELECT database_id FROM mobile_identity WHERE id=1", String.class)))
            throw new ResponseStatusException(PRECONDITION_FAILED);
        return state(false);
    }

    private State state(boolean alreadyStopped) {
        var current = days.current();
        return new State(current.zone().getId(), current.cutoff().toString(), System.currentTimeMillis(),
                timers.running(), alreadyStopped);
    }

    @Transactional
    public State change(String database, Command c) {
        // Take the SQLite writer lock before reading a receipt, the active run or its day entry.
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?", database) != 1)
            throw new ResponseStatusException(PRECONDITION_FAILED);
        long now = System.currentTimeMillis();
        var current = days.current();
        if (c.runId() == null || c.topicId() <= 0 || c.startedAt() <= 0 || c.startedAt() > c.now()
                || c.now() < now - 10000 || c.now() > now + 10000 || !current.zone().getId().equals(c.zone())
                || (c.parallel() && !c.keepIdle()) || (!c.create() && c.stoppedAt() == null)
                || (c.stoppedAt() != null && (c.stoppedAt() < c.startedAt() || c.stoppedAt() > c.now())))
            throw new ResponseStatusException(BAD_REQUEST);

        String id = c.runId().toString();
        var running = timers.running();
        var active = running.stream().filter(t -> t.runId().equals(id)).findFirst().orElse(null);
        if (active != null && (active.topicId() != c.topicId() || active.keepIdle() != c.keepIdle()
                || active.parallel() != c.parallel() || (!c.create() && active.startedAt() != c.startedAt())))
            throw new ResponseStatusException(CONFLICT);

        if (c.create()) {
            // Keep a start receipt even after a browser stops or deletes the run. A lost
            // HTTP response must never start the same stopwatch a second time.
            String key = "watch/" + id;
            String signature = c.topicId() + "/" + c.startedAt() + "/" + c.keepIdle() + "/" + c.parallel();
            var receipts = db.queryForList("SELECT fingerprint FROM mobile_receipts WHERE operation_id=?", String.class, key);
            if (!receipts.isEmpty()) {
                if (!signature.equals(receipts.get(0))) throw new ResponseStatusException(CONFLICT);
                if (active == null) return state(true);
            } else {
                if (active != null) throw new ResponseStatusException(CONFLICT);
                create(c, current, running, now);
                db.update("INSERT INTO mobile_receipts(operation_id,fingerprint,revision) VALUES (?,?,'watch')", key, signature);
                return state(false);
            }
        }
        if (active == null) return state(true);
        // Only a matching run can be stopped. A subsequent run of the same topic is unrelated.
        if (c.stoppedAt() != null) {
            if (!c.keepIdle() && c.stoppedAt() < now - 10000) throw new ResponseStatusException(CONFLICT);
            timers.stopAt(c.runId(), c.keepIdle() ? c.stoppedAt() : now);
        }
        return state(false);
    }

    private void create(Command c, DayBoundary current, List<EntryStopwatches.Running> running, long now) {
        if (!c.keepIdle() && (c.startedAt() < now - 10000 || c.stoppedAt() != null))
            throw new ResponseStatusException(CONFLICT);
        if (db.queryForObject("SELECT count(*) FROM topics WHERE id=?", Integer.class, c.topicId()) != 1)
            throw new ResponseStatusException(NOT_FOUND);
        long start = c.keepIdle() ? c.startedAt() : now;
        long end = c.stoppedAt() == null ? now : c.stoppedAt();
        for (var other : running) {
            if (other.topicId() == c.topicId() && (c.stoppedAt() == null || end > other.startedAt()))
                throw new ResponseStatusException(CONFLICT);
        }
        // Concurrent activities may overlap by design, but two phones must not duplicate one walk.
        if (c.parallel() && Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_time_intervals i JOIN entries e ON e.id=i.entry_id
                              WHERE e.topic_id=? AND i.started_at < ? AND i.ended_at > ?)
                """, Boolean.class, c.topicId(), end, start))) throw new ResponseStatusException(CONFLICT);

        var period = current;
        if (c.keepIdle() && c.cutoff() != null && !c.cutoff().isBlank()) {
            if (!c.cutoff().matches("([01][0-9]|2[0-3]):[0-5][0-9]")) throw new ResponseStatusException(BAD_REQUEST);
            period = new DayBoundary(current.zone(), LocalTime.parse(c.cutoff()));
        }
        if (c.stoppedAt() != null) {
            // Both events happened offline. No transient server timer, idle change or live reservation.
            long seconds = (end - start) / 1000;
            if (c.parallel() && seconds > 0) {
                long entry = credits.timerEntry(c.topicId(), start, period);
                var span = new EntryTimeCredits.Interval(start, start + seconds * 1000, true);
                credits.credit(entry, start, List.of(span), seconds, null, period);
            }
            return;
        }
        long entry = credits.timerEntry(c.topicId(), start, period);
        timers.startAt(entry, c.runId(), period.cutoff(), c.keepIdle(), c.parallel(), start);
    }
}
