-- Entry and topic IDs are historical values, so deleting the live rows preserves history.
CREATE TABLE entries_audit (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    entry_id INTEGER NOT NULL,
    occurred_at_ms INTEGER NOT NULL,
    operation TEXT NOT NULL CHECK (operation IN ('INSERT', 'UPDATE', 'DELETE')),
    subject TEXT NOT NULL CHECK (subject IN ('ENTRY', 'NOTE')),
    username TEXT,
    request_id TEXT,
    before_topic_id INTEGER,
    before_topic_name TEXT,
    before_date_ms INTEGER,
    before_status INTEGER,
    before_note TEXT,
    after_topic_id INTEGER,
    after_topic_name TEXT,
    after_date_ms INTEGER,
    after_status INTEGER,
    after_note TEXT
);

CREATE INDEX idx_entries_audit_entry ON entries_audit(entry_id, id DESC);
CREATE INDEX idx_entries_audit_deleted_topic ON entries_audit(before_topic_id, id DESC)
    WHERE operation = 'DELETE';

CREATE TRIGGER audit_entries_insert
AFTER INSERT ON entries
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        VALUES (NEW.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
                'INSERT', 'ENTRY',
               NEW.topic_id, (SELECT name FROM topics WHERE id = NEW.topic_id),
               NEW.date_millis_ymd, NEW.status, (SELECT content FROM notes WHERE entry_id = NEW.id));
END;

CREATE TRIGGER audit_entries_update
AFTER UPDATE ON entries
WHEN OLD.topic_id IS NOT NEW.topic_id OR OLD.date_millis_ymd IS NOT NEW.date_millis_ymd OR OLD.status IS NOT NEW.status
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        VALUES (OLD.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
                'UPDATE', 'ENTRY',
               OLD.topic_id, (SELECT name FROM topics WHERE id = OLD.topic_id),
               OLD.date_millis_ymd, OLD.status, (SELECT content FROM notes WHERE entry_id = OLD.id),
               NEW.topic_id, (SELECT name FROM topics WHERE id = NEW.topic_id),
               NEW.date_millis_ymd, NEW.status, (SELECT content FROM notes WHERE entry_id = NEW.id));
END;

CREATE TRIGGER audit_entries_delete
BEFORE DELETE ON entries
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note)
        VALUES (OLD.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
                'DELETE', 'ENTRY',
               OLD.topic_id, (SELECT name FROM topics WHERE id = OLD.topic_id),
               OLD.date_millis_ymd, OLD.status, (SELECT content FROM notes WHERE entry_id = OLD.id));
END;

-- Note edits are changes to the same entry and retain both entry and note snapshots.

CREATE TRIGGER audit_notes_insert
AFTER INSERT ON notes WHEN NEW.content IS NOT NULL
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        SELECT e.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
               'UPDATE', 'NOTE', e.topic_id, t.name, e.date_millis_ymd, e.status, NULL,
               e.topic_id, t.name, e.date_millis_ymd, e.status, NEW.content
        FROM entries e LEFT JOIN topics t ON t.id = e.topic_id WHERE e.id = NEW.entry_id;
END;

CREATE TRIGGER audit_notes_update
AFTER UPDATE ON notes
WHEN OLD.content IS NOT NEW.content OR OLD.entry_id IS NOT NEW.entry_id
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        SELECT e.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
               'UPDATE', 'NOTE', e.topic_id, t.name, e.date_millis_ymd, e.status, OLD.content,
               e.topic_id, t.name, e.date_millis_ymd, e.status, NULL
        FROM entries e LEFT JOIN topics t ON t.id = e.topic_id WHERE e.id = OLD.entry_id AND OLD.entry_id IS NOT NEW.entry_id;
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        SELECT e.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
               'UPDATE', 'NOTE', e.topic_id, t.name, e.date_millis_ymd, e.status, CASE WHEN OLD.entry_id = NEW.entry_id THEN OLD.content END,
               e.topic_id, t.name, e.date_millis_ymd, e.status, NEW.content
        FROM entries e LEFT JOIN topics t ON t.id = e.topic_id WHERE e.id = NEW.entry_id;
END;

CREATE TRIGGER audit_notes_delete
AFTER DELETE ON notes WHEN OLD.content IS NOT NULL
BEGIN
    INSERT INTO entries_audit(entry_id, occurred_at_ms, operation, subject,
        before_topic_id, before_topic_name, before_date_ms, before_status, before_note,
        after_topic_id, after_topic_name, after_date_ms, after_status, after_note)
        SELECT e.id, CAST(strftime('%s', 'now') AS INTEGER) * 1000 + CAST(substr(strftime('%f', 'now'), 4, 3) AS INTEGER),
               'UPDATE', 'NOTE', e.topic_id, t.name, e.date_millis_ymd, e.status, OLD.content,
               e.topic_id, t.name, e.date_millis_ymd, e.status, NULL
        FROM entries e LEFT JOIN topics t ON t.id = e.topic_id WHERE e.id = OLD.entry_id;
END;
