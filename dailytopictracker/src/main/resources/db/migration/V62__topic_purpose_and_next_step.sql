-- Optional planning hints. Entry notes, timestamps and scores keep their existing meaning.
ALTER TABLE topics ADD COLUMN move_purpose TEXT NOT NULL DEFAULT 'GENERAL'
    CHECK (move_purpose IN ('GENERAL','CHECK','HABIT','PROJECT','MAINTENANCE','EVENT','MEASUREMENT','WAITING','AVOID'));
ALTER TABLE topics ADD COLUMN move_minimum INTEGER CHECK (move_minimum BETWEEN 1 AND 1440);
ALTER TABLE topics ADD COLUMN move_usual INTEGER CHECK (move_usual BETWEEN 1 AND 1440 AND move_usual >= move_minimum);
ALTER TABLE topics ADD COLUMN move_energy TEXT NOT NULL DEFAULT 'ANY' CHECK (move_energy IN ('ANY','LOW','NORMAL','HIGH'));
ALTER TABLE topics ADD COLUMN move_place TEXT NOT NULL DEFAULT 'ANY' CHECK (move_place IN ('ANY','HOME','OUTSIDE','DESK','PHONE'));
ALTER TABLE topics ADD COLUMN move_from TEXT;
ALTER TABLE topics ADD COLUMN move_until TEXT;
ALTER TABLE topics ADD COLUMN next_step TEXT NOT NULL DEFAULT '' CHECK (length(next_step) <= 500);
ALTER TABLE topics ADD COLUMN move_revision INTEGER NOT NULL DEFAULT 0;
