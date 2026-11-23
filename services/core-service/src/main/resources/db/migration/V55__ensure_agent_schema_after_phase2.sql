-- Phase 2 migrations use versions V52-V54. A database that ran Phase 2 before
-- merging Phase 3A will ignore Agent migrations V48-V51 by default, so ensure
-- the final Agent schema exists at a new forward-only version.
-- On databases that already ran V48-V51, these statements are idempotent.

CREATE TABLE IF NOT EXISTS agent_conversations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, farm_id)
);

CREATE INDEX IF NOT EXISTS idx_agent_conversations_owner
    ON agent_conversations (farm_id, created_by, updated_at DESC);

CREATE TABLE IF NOT EXISTS agent_messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    role VARCHAR(12) NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    content TEXT NOT NULL CHECK (length(content) BETWEEN 1 AND 2000),
    tool_name VARCHAR(80),
    tool_result JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_agent_messages_conversation
        FOREIGN KEY (conversation_id, farm_id)
        REFERENCES agent_conversations (id, farm_id) ON DELETE CASCADE,
    CONSTRAINT ck_agent_message_tool_result_size
        CHECK (tool_result IS NULL OR octet_length(tool_result::text) <= 32768)
);

CREATE INDEX IF NOT EXISTS idx_agent_messages_conversation
    ON agent_messages (conversation_id, created_at, id);

CREATE TABLE IF NOT EXISTS agent_action_proposals (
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
        CHECK (execution_status IN ('NOT_EXECUTED', 'SUCCEEDED', 'EXPIRED')),
    result_resource_id UUID,
    executed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (clock_timestamp() + INTERVAL '10 minutes'),
    decided_at TIMESTAMPTZ,
    CONSTRAINT fk_agent_proposal_conversation FOREIGN KEY (conversation_id, farm_id)
        REFERENCES agent_conversations (id, farm_id),
    CONSTRAINT agent_action_execution_result_ck
        CHECK (
            (execution_status = 'SUCCEEDED' AND result_resource_id IS NOT NULL AND executed_at IS NOT NULL)
            OR (execution_status <> 'SUCCEEDED' AND result_resource_id IS NULL AND executed_at IS NULL)
        )
);

CREATE INDEX IF NOT EXISTS idx_agent_proposal_owner
    ON agent_action_proposals (farm_id, created_by, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_agent_proposal_expiry
    ON agent_action_proposals (expires_at) WHERE confirmation_status = 'PENDING';

CREATE TABLE IF NOT EXISTS agent_action_proposal_events (
    id UUID PRIMARY KEY,
    proposal_id UUID NOT NULL REFERENCES agent_action_proposals (id),
    actor_id UUID NOT NULL REFERENCES users (id),
    event_type VARCHAR(16) NOT NULL
        CHECK (event_type IN ('CREATE', 'CONFIRM', 'REJECT', 'EXPIRE', 'EXEC_OK', 'EXEC_FAIL', 'EXEC_EXPIRE')),
    failure_code VARCHAR(64),
    event_seq BIGINT GENERATED ALWAYS AS IDENTITY,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT agent_action_failure_code_ck
        CHECK (
            (event_type = 'EXEC_FAIL' AND failure_code IS NOT NULL)
            OR (event_type <> 'EXEC_FAIL' AND failure_code IS NULL)
        )
);

CREATE INDEX IF NOT EXISTS idx_agent_proposal_events
    ON agent_action_proposal_events (proposal_id, created_at, id);
CREATE UNIQUE INDEX IF NOT EXISTS idx_agent_proposal_event_seq
    ON agent_action_proposal_events (proposal_id, event_seq DESC);
