CREATE TABLE custom_topic_lists (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 120),
    icon_key TEXT,
    parent_id INTEGER REFERENCES custom_topic_lists(id) ON DELETE SET NULL,
    CHECK (parent_id IS NULL OR parent_id <> id)
);

CREATE INDEX idx_custom_topic_lists_parent ON custom_topic_lists(parent_id);

CREATE TABLE custom_topic_list_members (
    list_id INTEGER NOT NULL REFERENCES custom_topic_lists(id) ON DELETE CASCADE,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    PRIMARY KEY (list_id, topic_id)
);

CREATE INDEX idx_custom_topic_list_members_topic ON custom_topic_list_members(topic_id);

-- The triggers also cover SQLite connections with foreign_keys disabled.
CREATE TRIGGER custom_topic_lists_promote_children
BEFORE DELETE ON custom_topic_lists
BEGIN
    UPDATE custom_topic_lists SET parent_id = OLD.parent_id WHERE parent_id = OLD.id;
    DELETE FROM custom_topic_list_members WHERE list_id = OLD.id;
END;

CREATE TRIGGER topics_remove_custom_list_memberships
AFTER DELETE ON topics
BEGIN
    DELETE FROM custom_topic_list_members WHERE topic_id = OLD.id;
END;
