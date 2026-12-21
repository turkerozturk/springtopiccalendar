-- Keep the choice on the active run so a restart or a second browser cannot change its accounting.
ALTER TABLE entry_stopwatches ADD COLUMN keep_idle INTEGER NOT NULL DEFAULT 0 CHECK (keep_idle IN (0, 1));
ALTER TABLE countdown_reservation ADD COLUMN keep_idle INTEGER NOT NULL DEFAULT 0 CHECK (keep_idle IN (0, 1));

DROP TRIGGER idle_before_first_stopwatch;
DROP TRIGGER idle_after_last_stopwatch;
DROP TRIGGER idle_after_countdown_insert;
DROP TRIGGER idle_after_countdown_update;
DROP TRIGGER idle_after_countdown_release;

-- Only the first successful time-recording start interrupts Idle. Failed duplicate starts do nothing.
CREATE TRIGGER idle_after_first_stopwatch AFTER INSERT ON entry_stopwatches
WHEN NEW.keep_idle = 0 AND NOT EXISTS (
    SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0 AND run_id <> NEW.run_id
)
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, NEW.started_at FROM idle_clock WHERE idle_since <= NEW.started_at - 1000;
END;

CREATE TRIGGER idle_after_last_stopwatch AFTER DELETE ON entry_stopwatches
WHEN OLD.keep_idle = 0 AND NOT EXISTS (SELECT 1 FROM entry_stopwatches WHERE keep_idle = 0)
BEGIN
    UPDATE idle_clock SET idle_since = CAST(unixepoch('subsec') * 1000 AS INTEGER) WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_insert AFTER INSERT ON countdown_reservation
WHEN NEW.keep_idle = 0
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, CAST(unixepoch('subsec') * 1000 AS INTEGER) FROM idle_clock
    WHERE idle_since <= CAST(unixepoch('subsec') * 1000 AS INTEGER) - 1000;
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_update AFTER UPDATE ON countdown_reservation
WHEN NEW.keep_idle = 0
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, CAST(unixepoch('subsec') * 1000 AS INTEGER) FROM idle_clock
    WHERE idle_since <= CAST(unixepoch('subsec') * 1000 AS INTEGER) - 1000;
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_release AFTER DELETE ON countdown_reservation
WHEN OLD.keep_idle = 0 AND OLD.expires_at > unixepoch('subsec') * 1000
BEGIN
    UPDATE idle_clock SET idle_since = CAST(unixepoch('subsec') * 1000 AS INTEGER) WHERE id = 1;
END;
