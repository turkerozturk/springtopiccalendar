CREATE TABLE idle_clock (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    idle_since INTEGER NOT NULL
);

INSERT INTO idle_clock(id, idle_since)
VALUES (1, COALESCE((SELECT MAX(expires_at) FROM countdown_reservation
                    WHERE expires_at > unixepoch('subsec') * 1000),
                   CAST(unixepoch('subsec') * 1000 AS INTEGER)));

CREATE TRIGGER idle_after_countdown_insert AFTER INSERT ON countdown_reservation
BEGIN
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_update AFTER UPDATE ON countdown_reservation
BEGIN
    UPDATE idle_clock SET idle_since = NEW.expires_at WHERE id = 1;
END;

CREATE TRIGGER idle_after_countdown_release AFTER DELETE ON countdown_reservation
WHEN OLD.expires_at > unixepoch('subsec') * 1000
BEGIN
    UPDATE idle_clock SET idle_since = CAST(unixepoch('subsec') * 1000 AS INTEGER) WHERE id = 1;
END;

CREATE TRIGGER idle_after_last_stopwatch AFTER DELETE ON entry_stopwatches
WHEN NOT EXISTS (SELECT 1 FROM entry_stopwatches)
BEGIN
    UPDATE idle_clock SET idle_since = CAST(unixepoch('subsec') * 1000 AS INTEGER) WHERE id = 1;
END;
