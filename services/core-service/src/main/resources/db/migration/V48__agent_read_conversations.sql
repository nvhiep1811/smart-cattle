CREATE TABLE agent_conversations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, farm_id)
);

CREATE INDEX idx_agent_conversations_owner
    ON agent_conversations (farm_id, created_by, updated_at DESC);

CREATE TABLE agent_messages (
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

CREATE INDEX idx_agent_messages_conversation
    ON agent_messages (conversation_id, created_at, id);
