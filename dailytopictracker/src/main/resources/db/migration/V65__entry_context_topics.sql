-- A place or contact is a topic, not an extra dated entry or an entry network event.
-- Keep its role at the time of selection even if the topic is edited later.
CREATE TABLE entry_context_topics (
    entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    kind TEXT NOT NULL CHECK (kind IN ('place', 'contact')),
    PRIMARY KEY (entry_id, topic_id)
);
CREATE INDEX idx_entry_context_topic ON entry_context_topics(topic_id, entry_id);

-- Bulk deletes can also run on connections with SQLite foreign keys disabled.
CREATE TRIGGER entries_remove_context BEFORE DELETE ON entries
BEGIN
    DELETE FROM entry_context_topics WHERE entry_id = OLD.id;
END;
CREATE TRIGGER topics_remove_context BEFORE DELETE ON topics
BEGIN
    DELETE FROM entry_context_topics WHERE topic_id = OLD.id;
END;
