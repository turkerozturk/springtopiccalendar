-- A planned entry may predate the work by months. Freeze weight when it first becomes Done.
-- Historical topic weights were not recorded, so start with the currently visible scores.
ALTER TABLE entries ADD COLUMN weight_snapshot INTEGER;

UPDATE entries SET weight_snapshot = (SELECT weight FROM topics WHERE id = entries.topic_id)
WHERE status = 1;

-- Both JDBC and JPA create entries. Preserve an explicit snapshot supplied by a database export.
CREATE TRIGGER entries_weight_on_insert AFTER INSERT ON entries
WHEN NEW.status = 1 AND NEW.weight_snapshot IS NULL
BEGIN
    UPDATE entries SET weight_snapshot = (SELECT weight FROM topics WHERE id = NEW.topic_id)
    WHERE id = NEW.id;
END;

CREATE TRIGGER entries_weight_on_done AFTER UPDATE OF status ON entries
WHEN NEW.status = 1 AND NEW.weight_snapshot IS NULL
BEGIN
    UPDATE entries SET weight_snapshot = (SELECT weight FROM topics WHERE id = NEW.topic_id)
    WHERE id = NEW.id;
END;
