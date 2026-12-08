CREATE TABLE crontab (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    name TEXT NOT NULL,
    expression TEXT NOT NULL,
    enabled INTEGER NOT NULL DEFAULT 1 CHECK (enabled IN (0, 1))
);

CREATE INDEX idx_crontab_topic ON crontab (topic_id, id);

CREATE TRIGGER delete_crontab_for_topic AFTER DELETE ON topics
BEGIN
    DELETE FROM crontab WHERE topic_id = OLD.id;
END;
