CREATE TABLE tag_profiles (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL COLLATE NOCASE UNIQUE CHECK(length(trim(name)) BETWEEN 1 AND 100)
);

-- Keep the original text when a tag disappears from the topic catalog.
CREATE TABLE tag_profile_tags (
    profile_id INTEGER NOT NULL REFERENCES tag_profiles(id) ON DELETE CASCADE,
    tag TEXT NOT NULL,
    PRIMARY KEY (profile_id, tag)
);
