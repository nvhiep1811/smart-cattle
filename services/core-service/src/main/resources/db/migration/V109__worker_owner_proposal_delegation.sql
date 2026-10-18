-- SELF remains the legacy path. Delegation adds authority metadata, not another lifecycle.
ALTER TABLE agent_action_proposals
    ADD COLUMN approval_mode VARCHAR(8) NOT NULL DEFAULT 'SELF'
        CHECK (approval_mode IN ('SELF','OWNER')),
    ADD CONSTRAINT ck_delegated_proposal_expiry CHECK (
        approval_mode<>'OWNER' OR (expires_at>created_at AND expires_at<=created_at+interval '24 hours')),
    ADD CONSTRAINT uq_proposal_delegation_source UNIQUE (id,farm_id,created_by);
ALTER TABLE farm_memberships ADD CONSTRAINT uq_membership_delegation_identity UNIQUE (id,farm_id,user_id);

CREATE TABLE business_proposal_delegations (
    proposal_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    requester_id UUID NOT NULL,
    requester_membership_id UUID NOT NULL,
    requester_membership_version BIGINT NOT NULL CHECK (requester_membership_version>=0),
    requester_token_version BIGINT NOT NULL CHECK (requester_token_version>=0),
    policy_version VARCHAR(32) NOT NULL DEFAULT 'worker-owner-v1' CHECK (policy_version='worker-owner-v1'),
    request_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    request_conversation_id UUID,
    request_tool_name VARCHAR(40) NOT NULL,
    approver_id UUID,
    approver_membership_id UUID,
    approver_membership_version BIGINT CHECK (approver_membership_version>=0),
    approver_token_version BIGINT CHECK (approver_token_version>=0),
    decision VARCHAR(10) CHECK (decision IN ('APPROVE','REJECT','WITHDRAW')),
    decision_actor_id UUID REFERENCES users(id),
    decided_at TIMESTAMPTZ,
    CONSTRAINT fk_delegation_source FOREIGN KEY (proposal_id,farm_id,requester_id)
        REFERENCES agent_action_proposals(id,farm_id,created_by),
    CONSTRAINT fk_delegation_requester FOREIGN KEY (requester_membership_id,farm_id,requester_id)
        REFERENCES farm_memberships(id,farm_id,user_id),
    CONSTRAINT fk_delegation_approver FOREIGN KEY (approver_membership_id,farm_id,approver_id)
        REFERENCES farm_memberships(id,farm_id,user_id),
    CONSTRAINT ck_delegation_decision CHECK (
        (decision IS NULL AND decision_actor_id IS NULL AND decided_at IS NULL
            AND approver_id IS NULL AND approver_membership_id IS NULL
            AND approver_membership_version IS NULL AND approver_token_version IS NULL)
        OR (decision IS NOT NULL AND decision_actor_id IS NOT NULL AND decided_at IS NOT NULL AND (
            (decision='APPROVE' AND approver_id IS NOT NULL AND approver_id<>requester_id
                AND approver_membership_id IS NOT NULL AND approver_membership_version IS NOT NULL
                AND approver_token_version IS NOT NULL AND decision_actor_id=approver_id)
            OR (decision IN ('REJECT','WITHDRAW') AND approver_id IS NULL AND approver_membership_id IS NULL
                AND approver_membership_version IS NULL AND approver_token_version IS NULL
                AND ((decision='WITHDRAW' AND decision_actor_id=requester_id)
                    OR (decision='REJECT' AND decision_actor_id<>requester_id)))
        ))
    )
);

CREATE INDEX idx_delegated_proposal_queue ON agent_action_proposals(farm_id,created_at DESC,id DESC)
    WHERE approval_mode='OWNER';
CREATE INDEX idx_delegated_proposal_pending ON agent_action_proposals(farm_id,created_by,expires_at)
    WHERE approval_mode='OWNER' AND confirmation_status IN ('PENDING','CONFIRMED_PENDING_EXECUTION')
        AND execution_status='NOT_EXECUTED';
CREATE UNIQUE INDEX uq_delegated_agent_request
    ON business_proposal_delegations(farm_id,requester_id,request_conversation_id,request_tool_name,request_key)
    WHERE request_conversation_id IS NOT NULL;
-- A derived namespace makes the database unique constraint authoritative, including concurrent inserts.
-- MCP keeps its original root unique index; null conversation IDs never invent an Agent conversation.
CREATE FUNCTION derive_delegation_request_namespace() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    root agent_action_proposals%ROWTYPE;
BEGIN
    SELECT * INTO root FROM agent_action_proposals WHERE id=NEW.proposal_id;
    IF NOT FOUND OR root.approval_mode<>'OWNER' OR root.farm_id<>NEW.farm_id OR root.created_by<>NEW.requester_id THEN
        RAISE EXCEPTION 'Delegation must bind its OWNER source identity' USING ERRCODE='23514';
    END IF;
    IF root.origin='MCP' AND (root.mcp_idempotency_key IS DISTINCT FROM NEW.request_key
        OR root.mcp_fingerprint IS DISTINCT FROM NEW.request_fingerprint) THEN
        RAISE EXCEPTION 'Delegation must preserve its MCP request identity' USING ERRCODE='23514';
    END IF;
    NEW.request_conversation_id:=root.conversation_id;
    NEW.request_tool_name:=root.tool_name;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_delegation_request_namespace BEFORE INSERT ON business_proposal_delegations
    FOR EACH ROW EXECUTE FUNCTION derive_delegation_request_namespace();

CREATE FUNCTION prevent_proposal_approval_mode_rewrite() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.approval_mode IS DISTINCT FROM OLD.approval_mode THEN
        RAISE EXCEPTION 'Proposal approval mode is immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_proposal_approval_mode_immutable BEFORE UPDATE ON agent_action_proposals
    FOR EACH ROW EXECUTE FUNCTION prevent_proposal_approval_mode_rewrite();

CREATE FUNCTION prevent_delegation_binding_rewrite() RETURNS TRIGGER LANGUAGE plpgsql AS $$
BEGIN
    IF ROW(NEW.proposal_id,NEW.farm_id,NEW.requester_id,NEW.requester_membership_id,
           NEW.requester_membership_version,NEW.requester_token_version,NEW.policy_version,NEW.request_key,NEW.request_fingerprint,
           NEW.request_conversation_id,NEW.request_tool_name)
       IS DISTINCT FROM
       ROW(OLD.proposal_id,OLD.farm_id,OLD.requester_id,OLD.requester_membership_id,
           OLD.requester_membership_version,OLD.requester_token_version,OLD.policy_version,OLD.request_key,OLD.request_fingerprint,
           OLD.request_conversation_id,OLD.request_tool_name)
       OR (OLD.decision IS NOT NULL AND
           ROW(NEW.decision,NEW.decision_actor_id,NEW.decided_at,NEW.approver_id,NEW.approver_membership_id,
               NEW.approver_membership_version,NEW.approver_token_version)
           IS DISTINCT FROM
           ROW(OLD.decision,OLD.decision_actor_id,OLD.decided_at,OLD.approver_id,OLD.approver_membership_id,
               OLD.approver_membership_version,OLD.approver_token_version)) THEN
        RAISE EXCEPTION 'Delegation provenance and recorded decision are immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER trg_delegation_binding_immutable BEFORE UPDATE ON business_proposal_delegations
    FOR EACH ROW EXECUTE FUNCTION prevent_delegation_binding_rewrite();

-- Validate final transaction state: root and binding must be inserted/decided atomically.
CREATE FUNCTION require_consistent_proposal_delegation() RETURNS TRIGGER LANGUAGE plpgsql AS $$
DECLARE
    proposal UUID;
    root agent_action_proposals%ROWTYPE;
    binding business_proposal_delegations%ROWTYPE;
BEGIN
    IF TG_TABLE_NAME='agent_action_proposals' THEN proposal:=NEW.id;
    ELSIF TG_OP='DELETE' THEN proposal:=OLD.proposal_id;
    ELSE proposal:=NEW.proposal_id;
    END IF;
    SELECT * INTO root FROM agent_action_proposals WHERE id=proposal;
    IF NOT FOUND THEN RETURN NULL; END IF;
    SELECT * INTO binding FROM business_proposal_delegations WHERE proposal_id=proposal;
    IF root.approval_mode='SELF' THEN
        IF FOUND THEN RAISE EXCEPTION 'SELF proposal cannot have a delegated binding' USING ERRCODE='23514'; END IF;
        RETURN NULL;
    END IF;
    IF NOT FOUND THEN RAISE EXCEPTION 'OWNER proposal requires its delegated binding' USING ERRCODE='23514'; END IF;
    IF binding.decision IS NULL THEN
        IF root.confirmation_status NOT IN ('PENDING','EXPIRED') OR root.execution_status<>'NOT_EXECUTED'
            OR (root.confirmation_status='PENDING' AND root.decided_at IS NOT NULL) THEN
            RAISE EXCEPTION 'Undecided delegation cannot be executed or confirmed' USING ERRCODE='23514';
        END IF;
    ELSIF binding.decision='APPROVE' THEN
        IF root.confirmation_status<>'CONFIRMED_PENDING_EXECUTION' OR root.decided_at IS DISTINCT FROM binding.decided_at THEN
            RAISE EXCEPTION 'Approval binding requires confirmed proposal' USING ERRCODE='23514';
        END IF;
    ELSE
        IF root.confirmation_status<>'REJECTED' OR root.execution_status<>'NOT_EXECUTED'
            OR root.decided_at IS DISTINCT FROM binding.decided_at THEN
            RAISE EXCEPTION 'Rejected or withdrawn delegation cannot execute' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NULL;
END;
$$;
CREATE CONSTRAINT TRIGGER trg_proposal_delegation_consistent
    AFTER INSERT OR UPDATE ON agent_action_proposals DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION require_consistent_proposal_delegation();
CREATE CONSTRAINT TRIGGER trg_delegation_proposal_consistent
    AFTER INSERT OR UPDATE OR DELETE ON business_proposal_delegations DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION require_consistent_proposal_delegation();

ALTER TABLE notifications ADD COLUMN delegated_event_key VARCHAR(100);
CREATE UNIQUE INDEX uq_delegated_notification_event ON notifications(farm_id,recipient_user_id,delegated_event_key)
    WHERE related_resource_type='DELEGATED_PROPOSAL';
