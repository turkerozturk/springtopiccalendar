CREATE TABLE game_days (
    day TEXT PRIMARY KEY NOT NULL,
    closed INTEGER NOT NULL DEFAULT 0 CHECK (closed IN (0, 1))
);

CREATE TABLE game_turns (
    day TEXT NOT NULL REFERENCES game_days(day) ON DELETE CASCADE,
    topic_id INTEGER NOT NULL REFERENCES topics(id) ON DELETE CASCADE,
    state TEXT NOT NULL CHECK (state IN ('ACTIVE', 'DONE', 'PROGRESS', 'STUCK', 'SKIPPED')),
    small INTEGER NOT NULL DEFAULT 0 CHECK (small IN (0, 1)),
    PRIMARY KEY (day, topic_id)
);

CREATE UNIQUE INDEX idx_game_turns_active ON game_turns(day) WHERE state = 'ACTIVE';

CREATE TRIGGER delete_game_turns_for_topic AFTER DELETE ON topics
BEGIN
    DELETE FROM game_turns WHERE topic_id = OLD.id;
END;
