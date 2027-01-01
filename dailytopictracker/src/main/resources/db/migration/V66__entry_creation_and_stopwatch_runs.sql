-- Server INSERT time remains in entries_audit. Older phones did not record the device time.
ALTER TABLE entries ADD COLUMN device_created_at_ms INTEGER;

-- Only checkpoints from the same running stopwatch may extend a previous interval.
ALTER TABLE entry_time_intervals ADD COLUMN stopwatch_run TEXT;
