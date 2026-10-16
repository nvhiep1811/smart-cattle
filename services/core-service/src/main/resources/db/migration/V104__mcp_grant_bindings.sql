-- Additive metadata only. Does not enable OAuth/MCP or alter existing Agent proposals.
CREATE TABLE mcp_grants (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id),
    farm_id UUID NOT NULL REFERENCES farms(id),
    client_id VARCHAR(128) NOT NULL,
    scopes VARCHAR(64) NOT NULL,
    user_token_version BIGINT NOT NULL CHECK (user_token_version >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT ck_mcp_grant_expiry CHECK (expires_at > created_at),
    CONSTRAINT ck_mcp_grant_scopes CHECK (scopes IN ('mcp.read','mcp.propose','mcp.propose mcp.read')),
    CONSTRAINT ck_mcp_grant_client CHECK (client_id ~ '^[A-Za-z0-9._:-]{1,128}$'),
    CONSTRAINT ck_mcp_grant_revoke CHECK (revoked_at IS NULL OR revoked_at >= created_at)
);
CREATE INDEX ix_mcp_grants_user_farm ON mcp_grants(user_id,farm_id);

CREATE FUNCTION protect_mcp_grant_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.user_id,NEW.farm_id,NEW.client_id,NEW.scopes,NEW.user_token_version,NEW.created_at,NEW.expires_at)
       IS DISTINCT FROM ROW(OLD.id,OLD.user_id,OLD.farm_id,OLD.client_id,OLD.scopes,OLD.user_token_version,OLD.created_at,OLD.expires_at)
       OR (OLD.revoked_at IS NOT NULL AND NEW.revoked_at IS DISTINCT FROM OLD.revoked_at) THEN
        RAISE EXCEPTION 'MCP consent binding is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_mcp_grant_binding BEFORE UPDATE ON mcp_grants
    FOR EACH ROW EXECUTE FUNCTION protect_mcp_grant_binding();
