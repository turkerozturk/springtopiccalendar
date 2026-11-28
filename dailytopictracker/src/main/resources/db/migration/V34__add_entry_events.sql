CREATE TABLE entry_events (
    id INTEGER PRIMARY KEY,
    event_date TEXT NOT NULL,
    source TEXT NOT NULL
);

CREATE INDEX idx_entry_events_date ON entry_events (event_date, id);

CREATE TABLE entry_event_members (
    event_id INTEGER NOT NULL REFERENCES entry_events(id) ON DELETE CASCADE,
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    PRIMARY KEY (event_id, entry_id)
);

CREATE INDEX idx_entry_event_members_entry ON entry_event_members (entry_id, event_id);

-- Category and topic deletions can delete entries in bulk. Clean up even on connections
-- that do not enable SQLite foreign-key enforcement.
CREATE TRIGGER entries_remove_event_members
BEFORE DELETE ON entries
BEGIN
    DELETE FROM entry_event_members WHERE entry_id = OLD.id;
END;

CREATE TRIGGER entry_event_members_remove_empty_event
AFTER DELETE ON entry_event_members
WHEN NOT EXISTS (SELECT 1 FROM entry_event_members WHERE event_id = OLD.event_id)
BEGIN
    DELETE FROM entry_events WHERE id = OLD.event_id;
END;

CREATE TRIGGER entry_events_remove_members
AFTER DELETE ON entry_events
BEGIN
    DELETE FROM entry_event_members WHERE event_id = OLD.id;
END;
