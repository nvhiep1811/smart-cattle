-- Additive shared storage. Agent proposals still require a real conversation;
-- MCP proposals use immutable consent provenance, never a synthetic conversation.
ALTER TABLE mcp_grants ADD CONSTRAINT uq_mcp_grant_proposal_binding UNIQUE(id,user_id,farm_id,client_id);

ALTER TABLE agent_action_proposals
    ALTER COLUMN conversation_id DROP NOT NULL,
    ADD COLUMN origin VARCHAR(20) NOT NULL DEFAULT 'INTERNAL_AGENT',
    ADD COLUMN mcp_client_id VARCHAR(128),
    ADD COLUMN mcp_grant_id UUID,
    ADD COLUMN mcp_idempotency_key UUID,
    ADD COLUMN mcp_fingerprint CHAR(64),
    ADD CONSTRAINT ck_shared_proposal_origin CHECK (
        (origin='INTERNAL_AGENT' AND conversation_id IS NOT NULL AND mcp_client_id IS NULL
          AND mcp_grant_id IS NULL AND mcp_idempotency_key IS NULL AND mcp_fingerprint IS NULL)
        OR
        (origin='MCP' AND conversation_id IS NULL AND mcp_client_id IS NOT NULL
          AND mcp_grant_id IS NOT NULL AND mcp_idempotency_key IS NOT NULL AND mcp_fingerprint IS NOT NULL
          AND mcp_fingerprint ~ '^[0-9a-f]{64}$')
    ),
    ADD CONSTRAINT fk_shared_proposal_mcp_binding FOREIGN KEY(mcp_grant_id,created_by,farm_id,mcp_client_id)
      REFERENCES mcp_grants(id,user_id,farm_id,client_id);

CREATE UNIQUE INDEX uq_mcp_proposal_request ON agent_action_proposals(mcp_client_id,created_by,farm_id,tool_name,mcp_idempotency_key)
    WHERE origin='MCP';

CREATE FUNCTION prevent_shared_proposal_rewrite() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.id,NEW.conversation_id,NEW.farm_id,NEW.created_by,NEW.tool_name,NEW.target_kind,NEW.target_id,
           NEW.proposed_changes,NEW.created_at,NEW.origin,NEW.mcp_client_id,NEW.mcp_grant_id,NEW.mcp_idempotency_key,NEW.mcp_fingerprint)
       IS DISTINCT FROM
       ROW(OLD.id,OLD.conversation_id,OLD.farm_id,OLD.created_by,OLD.tool_name,OLD.target_kind,OLD.target_id,
           OLD.proposed_changes,OLD.created_at,OLD.origin,OLD.mcp_client_id,OLD.mcp_grant_id,OLD.mcp_idempotency_key,OLD.mcp_fingerprint)
       OR NEW.expires_at>OLD.expires_at THEN
        RAISE EXCEPTION 'Proposal payload and provenance are immutable; expiry cannot be extended' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_shared_proposal_immutable BEFORE UPDATE ON agent_action_proposals
    FOR EACH ROW EXECUTE FUNCTION prevent_shared_proposal_rewrite();
