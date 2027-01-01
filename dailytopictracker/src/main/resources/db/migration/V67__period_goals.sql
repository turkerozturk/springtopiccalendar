-- Existing dates constrain daily repetitions. A period goal uses its thresholds once.
ALTER TABLE daily_goals ADD COLUMN is_period INTEGER NOT NULL DEFAULT 0
    CHECK (is_period IN (0,1) AND (is_period=0 OR (starts IS NOT NULL AND ends IS NOT NULL)));
