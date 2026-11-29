-- Separate digests-only persistence for opt-in MCP refresh credentials.
CREATE TABLE mcp_oauth_refresh_tokens (
    token_digest BYTEA PRIMARY KEY CHECK (octet_length(token_digest) = 32),
    grant_id UUID NOT NULL REFERENCES mcp_grants(id) ON DELETE CASCADE,
    resource TEXT NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    idle_expires_at TIMESTAMPTZ NOT NULL,
    grant_expires_at TIMESTAMPTZ NOT NULL,
    consumed_at TIMESTAMPTZ,
    CHECK (issued_at < idle_expires_at AND idle_expires_at <= grant_expires_at),
    CHECK (consumed_at IS NULL OR consumed_at >= issued_at)
);
CREATE UNIQUE INDEX uq_mcp_refresh_current ON mcp_oauth_refresh_tokens(grant_id) WHERE consumed_at IS NULL;
CREATE INDEX ix_mcp_refresh_grant ON mcp_oauth_refresh_tokens(grant_id);
CREATE INDEX ix_mcp_refresh_retention ON mcp_oauth_refresh_tokens(grant_expires_at, token_digest);
