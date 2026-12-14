ALTER TABLE idle_clock ADD COLUMN last_topic_id INTEGER;

CREATE TABLE idle_time_history (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    started_at INTEGER NOT NULL,
    ended_at INTEGER NOT NULL CHECK (ended_at >= started_at + 1000),
    assigned_at INTEGER,
    assigned_topic_id INTEGER
);
CREATE INDEX idle_time_history_pending ON idle_time_history(id DESC) WHERE assigned_at IS NULL;

DROP TRIGGER idle_after_countdown_insert;
DROP TRIGGER idle_after_countdown_update;

CREATE TRIGGER idle_after_countdown_insert AFTER INSERT ON countdown_reservation
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, CAST(unixepoch('subsec') * 1000 AS INTEGER) FROM idle_clock
    WHERE idle_since <= CAST(unixepoch('subsec') * 1000 AS INTEGER) - 1000;
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_update AFTER UPDATE ON countdown_reservation
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, CAST(unixepoch('subsec') * 1000 AS INTEGER) FROM idle_clock
    WHERE idle_since <= CAST(unixepoch('subsec') * 1000 AS INTEGER) - 1000;
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_before_first_stopwatch BEFORE INSERT ON entry_stopwatches
WHEN NOT EXISTS (SELECT 1 FROM entry_stopwatches)
BEGIN
    INSERT INTO idle_time_history(started_at, ended_at)
    SELECT idle_since, NEW.started_at FROM idle_clock WHERE idle_since <= NEW.started_at - 1000;
END;

CREATE TRIGGER idle_forget_deleted_topic AFTER DELETE ON topics
BEGIN
    UPDATE idle_clock SET last_topic_id = NULL WHERE last_topic_id = OLD.id;
END;
