ALTER TABLE topic_timer_messages ADD COLUMN loop_playback INTEGER NOT NULL DEFAULT 0
    CHECK (loop_playback IN (0, 1));

UPDATE topic_timer_messages
SET loop_playback = 1
WHERE phase = 'DURING'
  AND message_id IN (SELECT id FROM messages WHERE kind IN ('AUDIO_FILE', 'AUDIO_FOLDER'));
