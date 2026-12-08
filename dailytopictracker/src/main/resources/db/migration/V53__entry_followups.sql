CREATE TABLE topic_followup_rules (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    source_topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    target_topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    offset_days INTEGER CHECK (offset_days BETWEEN 0 AND 3652058),
    fixed_date TEXT,
    CHECK ((offset_days IS NULL) <> (fixed_date IS NULL))
);
CREATE INDEX idx_followup_rule_source ON topic_followup_rules(source_topic_id, id);
CREATE INDEX idx_followup_rule_target ON topic_followup_rules(target_topic_id);

CREATE TABLE entry_followups (
    event_id INTEGER PRIMARY KEY REFERENCES entry_events(id) ON DELETE CASCADE,
    source_entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    target_entry_id INTEGER NOT NULL REFERENCES entries(id) ON DELETE CASCADE,
    UNIQUE (source_entry_id, target_entry_id),
    CHECK (source_entry_id <> target_entry_id)
);
CREATE INDEX idx_followup_entry_target ON entry_followups(target_entry_id);

CREATE TRIGGER delete_entry_followup_events BEFORE DELETE ON entries
BEGIN
    DELETE FROM entry_events WHERE id IN (
        SELECT event_id FROM entry_followups WHERE source_entry_id = OLD.id OR target_entry_id = OLD.id
    );
END;

CREATE TRIGGER delete_entry_followup_row BEFORE DELETE ON entry_events
BEGIN
    DELETE FROM entry_followups WHERE event_id = OLD.id;
END;

CREATE TRIGGER delete_topic_followup_rules BEFORE DELETE ON topics
BEGIN
    DELETE FROM topic_followup_rules WHERE source_topic_id = OLD.id OR target_topic_id = OLD.id;
END;
