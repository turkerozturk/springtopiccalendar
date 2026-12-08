ALTER TABLE topics ADD COLUMN use_default_timer_messages INTEGER NOT NULL DEFAULT 1
    CHECK (use_default_timer_messages IN (0, 1));
