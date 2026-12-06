ALTER TABLE messages ADD COLUMN include_subfolders INTEGER NOT NULL DEFAULT 0
    CHECK (include_subfolders IN (0, 1));

ALTER TABLE topic_timer_messages ADD COLUMN shuffle_tracks INTEGER NOT NULL DEFAULT 0
    CHECK (shuffle_tracks IN (0, 1));
