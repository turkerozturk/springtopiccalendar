CREATE TABLE attachments (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    owner_kind TEXT NOT NULL CHECK (owner_kind IN ('entry', 'topic', 'category', 'category-group')),
    owner_id INTEGER NOT NULL,
    filename TEXT NOT NULL,
    storage_directory TEXT NOT NULL,
    storage_key TEXT NOT NULL UNIQUE,
    size_bytes INTEGER NOT NULL CHECK (size_bytes >= 0),
    mime_type TEXT NOT NULL,
    sha256 TEXT NOT NULL CHECK (length(sha256) = 64),
    uploaded_at_ms INTEGER NOT NULL,
    file_modified_at_ms INTEGER
);
CREATE INDEX idx_attachments_owner ON attachments(owner_kind, owner_id, id DESC);

-- Queue disk cleanup in the same transaction as the metadata deletion.
CREATE TABLE attachment_file_cleanup (
    id INTEGER PRIMARY KEY,
    storage_directory TEXT NOT NULL,
    storage_key TEXT NOT NULL,
    retry_after_ms INTEGER NOT NULL DEFAULT 0
);

CREATE TRIGGER attachments_queue_file_delete AFTER DELETE ON attachments
BEGIN
    INSERT INTO attachment_file_cleanup(id, storage_directory, storage_key)
    VALUES (OLD.id, OLD.storage_directory, OLD.storage_key);
END;

CREATE TRIGGER entries_remove_attachments AFTER DELETE ON entries
BEGIN
    DELETE FROM attachments WHERE owner_kind = 'entry' AND owner_id = OLD.id;
END;

CREATE TRIGGER topics_remove_attachments AFTER DELETE ON topics
BEGIN
    DELETE FROM attachments WHERE owner_kind = 'topic' AND owner_id = OLD.id;
END;

CREATE TRIGGER categories_remove_attachments AFTER DELETE ON categories
BEGIN
    DELETE FROM attachments WHERE owner_kind = 'category' AND owner_id = OLD.id;
END;

CREATE TRIGGER category_groups_remove_attachments AFTER DELETE ON category_groups
BEGIN
    DELETE FROM attachments WHERE owner_kind = 'category-group' AND owner_id = OLD.id;
END;
