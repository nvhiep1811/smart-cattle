-- Fresh credential authentication advances an account counter; refresh never advances it.
ALTER TABLE users ADD COLUMN authentication_generation BIGINT NOT NULL DEFAULT 0
    CHECK (authentication_generation >= 0);
ALTER TABLE refresh_tokens ADD COLUMN authentication_generation BIGINT NOT NULL DEFAULT 0
    CHECK (authentication_generation >= 0);
ALTER TABLE farm_memberships ADD COLUMN required_after_authentication_generation BIGINT
    CHECK (required_after_authentication_generation >= 0);
ALTER TABLE mcp_grants ADD COLUMN authentication_generation BIGINT NOT NULL DEFAULT 0
    CHECK (authentication_generation >= 0);

CREATE FUNCTION protect_authentication_generation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.authentication_generation < OLD.authentication_generation THEN
        RAISE EXCEPTION 'Authentication generation cannot move backwards';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_authentication_generation BEFORE UPDATE ON users
    FOR EACH ROW EXECUTE FUNCTION protect_authentication_generation();

CREATE FUNCTION protect_refresh_authentication_origin() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.user_id,NEW.family_id,NEW.authentication_generation)
       IS DISTINCT FROM ROW(OLD.user_id,OLD.family_id,OLD.authentication_generation) THEN
        RAISE EXCEPTION 'Refresh authentication origin is immutable';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_refresh_authentication_origin BEFORE UPDATE ON refresh_tokens
    FOR EACH ROW EXECUTE FUNCTION protect_refresh_authentication_origin();

CREATE FUNCTION protect_membership_authentication_cutoff() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.required_after_authentication_generation IS NOT NULL
       AND (NEW.required_after_authentication_generation IS NULL
         OR NEW.required_after_authentication_generation < OLD.required_after_authentication_generation) THEN
        RAISE EXCEPTION 'Membership authentication cutoff cannot move backwards';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_membership_authentication_cutoff BEFORE UPDATE ON farm_memberships
    FOR EACH ROW EXECUTE FUNCTION protect_membership_authentication_cutoff();

-- Retain all existing immutable consent fields, adding the originating login generation.
CREATE OR REPLACE FUNCTION protect_mcp_grant_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.user_id,NEW.farm_id,NEW.client_id,NEW.scopes,NEW.user_token_version,
           NEW.created_at,NEW.expires_at,NEW.authentication_generation)
       IS DISTINCT FROM ROW(OLD.id,OLD.user_id,OLD.farm_id,OLD.client_id,OLD.scopes,OLD.user_token_version,
                            OLD.created_at,OLD.expires_at,OLD.authentication_generation)
       OR (OLD.revoked_at IS NOT NULL AND NEW.revoked_at IS DISTINCT FROM OLD.revoked_at) THEN
        RAISE EXCEPTION 'MCP consent binding is immutable';
    END IF;
    RETURN NEW;
END;
$$;
