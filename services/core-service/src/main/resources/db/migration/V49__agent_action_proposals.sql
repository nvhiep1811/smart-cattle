CREATE TABLE agent_action_proposals (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL,
    farm_id UUID NOT NULL REFERENCES farms(id),
    created_by UUID NOT NULL REFERENCES users(id),
    tool_name VARCHAR(40) NOT NULL CHECK (tool_name = 'care_schedule.create'),
    target_kind VARCHAR(10) NOT NULL CHECK (target_kind IN ('BARN', 'CATTLE')),
    target_id UUID NOT NULL,
    proposed_changes JSONB NOT NULL CHECK (octet_length(proposed_changes::text) <= 8192),
    confirmation_status VARCHAR(40) NOT NULL DEFAULT 'PENDING'
        CHECK (confirmation_status IN ('PENDING', 'CONFIRMED_PENDING_EXECUTION', 'REJECTED', 'EXPIRED')),
    execution_status VARCHAR(20) NOT NULL DEFAULT 'NOT_EXECUTED'
        CHECK (execution_status = 'NOT_EXECUTED'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (clock_timestamp() + INTERVAL '10 minutes'),
    decided_at TIMESTAMPTZ,
    CONSTRAINT fk_agent_proposal_conversation FOREIGN KEY (conversation_id, farm_id)
        REFERENCES agent_conversations(id, farm_id)
);

CREATE INDEX idx_agent_proposal_owner
    ON agent_action_proposals(farm_id, created_by, created_at DESC);
CREATE INDEX idx_agent_proposal_expiry
    ON agent_action_proposals(expires_at) WHERE confirmation_status = 'PENDING';

CREATE TABLE agent_action_proposal_events (
    id UUID PRIMARY KEY,
    proposal_id UUID NOT NULL REFERENCES agent_action_proposals(id) ON DELETE CASCADE,
    actor_id UUID NOT NULL REFERENCES users(id),
    event_type VARCHAR(10) NOT NULL CHECK (event_type IN ('CREATE', 'CONFIRM', 'REJECT', 'EXPIRE')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX idx_agent_proposal_events
    ON agent_action_proposal_events(proposal_id, created_at, id);
