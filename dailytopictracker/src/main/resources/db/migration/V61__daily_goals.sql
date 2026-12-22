-- Only rules are stored. Progress and rewards are derived from the selected day's entries.
CREATE TABLE daily_goals (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL CHECK(length(trim(name)) BETWEEN 1 AND 100),
    scope TEXT NOT NULL CHECK(scope IN ('TOPIC','TAGS','CATEGORY','GROUP')),
    target_id INTEGER,
    tags TEXT NOT NULL DEFAULT '[]' CHECK(json_type(tags) = 'array'),
    rule TEXT NOT NULL CHECK(rule IN ('ANY','ALL','LIMIT')),
    done INTEGER,
    minutes INTEGER,
    additions INTEGER,
    points INTEGER NOT NULL DEFAULT 0 CHECK(points BETWEEN 0 AND 9999),
    badge TEXT NOT NULL DEFAULT '' CHECK(length(badge) <= 40),
    starts TEXT,
    ends TEXT,
    CHECK (scope <> 'TAGS' OR (target_id IS NULL AND json_array_length(tags) > 0)),
    CHECK (done IS NOT NULL OR minutes IS NOT NULL OR additions IS NOT NULL),
    CHECK (coalesce(done,1) >= (rule <> 'LIMIT') AND coalesce(minutes,1) >= (rule <> 'LIMIT')
           AND coalesce(additions,1) >= (rule <> 'LIMIT')),
    CHECK (ends IS NULL OR starts IS NULL OR starts <= ends)
);

-- Older catalogs can reuse a deleted integer ID. Keep the rule available for repair.
CREATE TRIGGER goal_topic_removed AFTER DELETE ON topics
BEGIN
    UPDATE daily_goals SET target_id=NULL WHERE scope='TOPIC' AND target_id=OLD.id;
END;
CREATE TRIGGER goal_category_removed AFTER DELETE ON categories
BEGIN
    UPDATE daily_goals SET target_id=NULL WHERE scope='CATEGORY' AND target_id=OLD.id;
END;
CREATE TRIGGER goal_group_removed AFTER DELETE ON category_groups
BEGIN
    UPDATE daily_goals SET target_id=NULL WHERE scope='GROUP' AND target_id=OLD.id;
END;
