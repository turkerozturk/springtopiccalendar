CREATE TABLE loop_habit_links (
    source_key TEXT PRIMARY KEY NOT NULL,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE
);

CREATE INDEX idx_loop_habit_links_topic ON loop_habit_links(topic_id);

CREATE TRIGGER topics_remove_loop_habit_links
AFTER DELETE ON topics
BEGIN
    DELETE FROM loop_habit_links WHERE topic_id = OLD.id;
END;
