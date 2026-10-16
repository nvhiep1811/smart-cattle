-- Stable server timestamp for native protocol retention, independent of Jackson metadata.
ALTER TABLE oauth2_authorization ADD COLUMN protocol_created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;
CREATE INDEX ix_mcp_oauth_retention ON oauth2_authorization(protocol_created_at,id);
