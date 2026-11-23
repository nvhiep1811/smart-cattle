ALTER TABLE refresh_tokens
    ADD COLUMN family_id UUID;

-- Keep every pre-migration session usable, while treating existing sessions
-- for one account as a single legacy family for replay containment.
UPDATE refresh_tokens
SET family_id = user_id
WHERE family_id IS NULL;

ALTER TABLE refresh_tokens
    ALTER COLUMN family_id SET NOT NULL;

CREATE INDEX idx_refresh_tokens_family_revoked
    ON refresh_tokens (family_id, revoked);
