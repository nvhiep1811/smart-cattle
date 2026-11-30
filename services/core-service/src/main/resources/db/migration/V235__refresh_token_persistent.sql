-- Preserves whether a browser session opted into "remember me" across refresh token rotations.
ALTER TABLE refresh_tokens
    ADD COLUMN persistent BOOLEAN NOT NULL DEFAULT TRUE;
