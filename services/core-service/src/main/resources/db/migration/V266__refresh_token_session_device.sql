-- Account session list: each signed-in device shows its browser, a coarse network prefix and when it signed in.
-- The full client address is never stored (IPv4 keeps /24, IPv6 keeps /48). Nullable: rows issued before this
-- migration simply show no device.
ALTER TABLE refresh_tokens
    ADD COLUMN user_agent VARCHAR(160),
    ADD COLUMN ip_prefix VARCHAR(64),
    ADD COLUMN signed_in_at TIMESTAMP WITH TIME ZONE;

-- The list reads a user's live rows newest first.
CREATE INDEX idx_refresh_tokens_user_live ON refresh_tokens (user_id, created_at DESC) WHERE revoked = false;
