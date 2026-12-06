ALTER TABLE entries ADD COLUMN duration_seconds BIGINT
    CHECK (duration_seconds IS NULL OR duration_seconds >= 0);
