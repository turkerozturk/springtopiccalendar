CREATE TABLE messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    kind TEXT NOT NULL CHECK (kind IN ('TEXT', 'AUDIO_FILE', 'AUDIO_FOLDER')),
    content TEXT NOT NULL
);

CREATE TABLE topic_timer_messages (
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    phase TEXT NOT NULL CHECK (phase IN ('START', 'DURING', 'END')),
    message_id INTEGER NOT NULL REFERENCES messages(id) ON DELETE CASCADE,
    PRIMARY KEY (topic_id, phase)
);

CREATE INDEX idx_topic_timer_messages_message ON topic_timer_messages(message_id);

CREATE TRIGGER delete_topic_timer_messages
AFTER DELETE ON topics
BEGIN
    DELETE FROM topic_timer_messages WHERE topic_id = OLD.id;
END;
