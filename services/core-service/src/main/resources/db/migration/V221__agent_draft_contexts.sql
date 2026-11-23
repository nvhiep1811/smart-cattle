CREATE TABLE agent_draft_contexts (
    conversation_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id),
    status VARCHAR(20) NOT NULL CHECK (status IN ('OPEN', 'COMPLETED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    context_json JSONB NOT NULL CHECK (octet_length(context_json::text) <= 16384),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    CONSTRAINT fk_agent_draft_contexts_conversation
        FOREIGN KEY (conversation_id, farm_id)
        REFERENCES agent_conversations (id, farm_id) ON DELETE CASCADE
);

CREATE INDEX idx_agent_draft_contexts_owner
    ON agent_draft_contexts (farm_id, created_by, updated_at DESC);
