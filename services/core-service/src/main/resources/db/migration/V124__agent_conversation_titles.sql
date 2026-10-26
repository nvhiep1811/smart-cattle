-- Nullable metadata preserves old conversations without mining historical prompts.
ALTER TABLE agent_conversations ADD COLUMN title VARCHAR(120);
ALTER TABLE agent_conversations ADD CONSTRAINT ck_agent_conversation_title
    CHECK (title IS NULL OR (char_length(title) BETWEEN 1 AND 120 AND btrim(title) <> ''));
