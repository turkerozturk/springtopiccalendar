CREATE TABLE entry_time_intervals (
    id INTEGER PRIMARY KEY,
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    started_at INTEGER NOT NULL,
    ended_at INTEGER NOT NULL CHECK (ended_at > started_at)
);

CREATE INDEX idx_entry_time_intervals_end ON entry_time_intervals(ended_at, started_at);
CREATE INDEX idx_entry_time_intervals_entry ON entry_time_intervals(entry_id);

CREATE TRIGGER delete_entry_time_intervals BEFORE DELETE ON entries
BEGIN
    DELETE FROM entry_time_intervals WHERE entry_id = OLD.id;
END;
