ALTER TABLE entries ADD COLUMN duration_count INTEGER NOT NULL DEFAULT 0 CHECK (duration_count >= 0);
UPDATE entries SET duration_count = 1 WHERE duration_seconds > 0;

ALTER TABLE countdown_reservation ADD COLUMN entry_id INTEGER;
CREATE TABLE entry_stopwatch_credits (
    run_id TEXT NOT NULL,
    entry_id INTEGER NOT NULL,
    PRIMARY KEY (run_id, entry_id)
);
CREATE TRIGGER delete_stopwatch_credits AFTER DELETE ON entry_stopwatches
BEGIN
    DELETE FROM entry_stopwatch_credits WHERE run_id = OLD.run_id;
END;
-- Active runs from an older build have already contributed to their original entry.
INSERT INTO entry_stopwatch_credits(run_id, entry_id)
SELECT run_id, entry_id FROM entry_stopwatches WHERE credited_at > started_at;
