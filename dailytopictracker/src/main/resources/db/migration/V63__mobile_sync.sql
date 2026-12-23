-- Identity lives in the database so that changing the database behind one URL
-- cannot silently send a phone's queue to unrelated topics with the same IDs.
CREATE TABLE mobile_identity (
    id INTEGER PRIMARY KEY CHECK(id=1),
    database_id TEXT NOT NULL
);
INSERT INTO mobile_identity VALUES (1, lower(hex(randomblob(16))));

-- Keep only retry metadata, never another copy of the user's note or file.
CREATE TABLE mobile_receipts (
    operation_id TEXT PRIMARY KEY NOT NULL,
    fingerprint TEXT NOT NULL,
    revision TEXT NOT NULL
) WITHOUT ROWID;
