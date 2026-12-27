-- A parallel stopwatch records time without taking it away from the shared idle clock.
-- Existing keep_idle timers stay display-only. Existing intervals still consume idle.
ALTER TABLE entry_stopwatches ADD COLUMN parallel INTEGER NOT NULL DEFAULT 0
    CHECK (parallel IN (0, 1) AND (parallel = 0 OR keep_idle = 1));
ALTER TABLE entry_time_intervals ADD COLUMN parallel INTEGER NOT NULL DEFAULT 0
    CHECK (parallel IN (0, 1));
