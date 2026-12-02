ALTER TABLE topics ADD COLUMN first_neutral_entry_date_millis_ymd BIGINT;

UPDATE topics
SET first_neutral_entry_date_millis_ymd = (
    SELECT MIN(e.date_millis_ymd)
    FROM entries e
    WHERE e.topic_id = topics.id AND e.status = 0
);
