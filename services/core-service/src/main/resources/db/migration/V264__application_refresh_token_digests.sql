-- One-way application-session cutover. Drain old Core instances before migration.
-- Never restore old bearer values on rollback. OAuth/MCP credentials are separate.
INSERT INTO revoked_authentication_origins(user_id, token_version, authentication_generation)
SELECT DISTINCT user_id, token_version, authentication_generation FROM refresh_tokens
ON CONFLICT DO NOTHING;

-- Use a separate domain so even a pre-cutover credential cannot match a live lookup.
UPDATE refresh_tokens
SET revoked = TRUE, token = encode(sha256(convert_to('retired-refresh:' || token, 'UTF8')), 'hex');

ALTER TABLE refresh_tokens ADD CONSTRAINT refresh_tokens_digest_only
    CHECK (token ~ '^[0-9a-f]{64}$');
