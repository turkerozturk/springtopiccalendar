CREATE TABLE entry_stopwatches (
    run_id TEXT PRIMARY KEY,
    entry_id INTEGER NOT NULL UNIQUE REFERENCES entries(id) ON DELETE CASCADE,
    topic_id INTEGER NOT NULL UNIQUE REFERENCES topics(id),
    started_at INTEGER NOT NULL,
    credited_at INTEGER NOT NULL
);

CREATE TABLE countdown_reservation (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    run_id TEXT NOT NULL,
    expires_at INTEGER NOT NULL
);

CREATE TRIGGER delete_entry_stopwatch AFTER DELETE ON entries
BEGIN
    DELETE FROM entry_stopwatches WHERE entry_id = OLD.id;
END;

CREATE TRIGGER move_entry_stopwatch AFTER UPDATE OF topic_id ON entries
WHEN OLD.topic_id IS NOT NEW.topic_id
BEGIN
    UPDATE entry_stopwatches SET topic_id = NEW.topic_id WHERE entry_id = NEW.id;
END;
