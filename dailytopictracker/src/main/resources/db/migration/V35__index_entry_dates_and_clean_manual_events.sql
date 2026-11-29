CREATE INDEX idx_entries_date ON entries (date_millis_ymd);

CREATE TRIGGER entry_event_members_remove_incomplete_manual_event
AFTER DELETE ON entry_event_members
WHEN EXISTS (SELECT 1 FROM entry_events WHERE id = OLD.event_id AND source = 'manual')
 AND (SELECT COUNT(*) FROM entry_event_members WHERE event_id = OLD.event_id) < 2
BEGIN
    DELETE FROM entry_events WHERE id = OLD.event_id;
END;
