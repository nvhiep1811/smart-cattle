CREATE TABLE support_conversations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    opened_by UUID NOT NULL REFERENCES users(id),
    last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_support_conversations_member
    ON support_conversations(farm_id, opened_by, created_at DESC, id DESC);
CREATE INDEX idx_support_conversations_admin
    ON support_conversations(created_at DESC, id DESC);
CREATE INDEX idx_support_conversations_admin_farm
    ON support_conversations(farm_id, created_at DESC, id DESC);

CREATE TABLE support_messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES support_conversations(id),
    sender_user_id UUID NOT NULL REFERENCES users(id),
    command_scope VARCHAR(20) NOT NULL CHECK (command_scope IN ('CREATE', 'MESSAGE')),
    command_key VARCHAR(128) NOT NULL CHECK (length(btrim(command_key)) > 0),
    content VARCHAR(10000) NOT NULL CHECK (length(btrim(content)) > 0),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (conversation_id, sequence),
    UNIQUE (conversation_id, sender_user_id, command_scope, command_key)
);

CREATE INDEX idx_support_messages_conversation
    ON support_messages(conversation_id, sequence ASC);
