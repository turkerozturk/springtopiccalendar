ALTER TABLE topics ADD COLUMN countdown_seconds INTEGER
    CHECK (countdown_seconds BETWEEN 1 AND 86400);

CREATE TABLE entry_countdown_saves (
    run_id TEXT PRIMARY KEY,
    entry_id BIGINT NOT NULL REFERENCES entries(id) ON DELETE CASCADE
);
CREATE INDEX idx_entry_countdown_saves_entry ON entry_countdown_saves(entry_id);
