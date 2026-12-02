ALTER TABLE custom_topic_lists ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0;

WITH initial_order AS (
    SELECT id, ROW_NUMBER() OVER (PARTITION BY parent_id ORDER BY name COLLATE NOCASE, id) AS position
    FROM custom_topic_lists
)
UPDATE custom_topic_lists
SET sort_order = (SELECT position FROM initial_order WHERE initial_order.id = custom_topic_lists.id);

DROP INDEX idx_custom_topic_lists_parent;
CREATE INDEX idx_custom_topic_lists_parent_order ON custom_topic_lists(parent_id, sort_order, id);

DROP TRIGGER custom_topic_lists_promote_children;
CREATE TRIGGER custom_topic_lists_promote_children
BEFORE DELETE ON custom_topic_lists
BEGIN
    UPDATE custom_topic_lists
    SET parent_id = OLD.parent_id, sort_order = promoted.position
    FROM (
        SELECT child.id,
            (SELECT COALESCE(MAX(sibling.sort_order), 0)
             FROM custom_topic_lists sibling WHERE sibling.parent_id IS OLD.parent_id)
            + ROW_NUMBER() OVER (ORDER BY child.sort_order, child.id) AS position
        FROM custom_topic_lists child WHERE child.parent_id = OLD.id
    ) AS promoted
    WHERE custom_topic_lists.id = promoted.id;

    DELETE FROM custom_topic_list_members WHERE list_id = OLD.id;
END;
