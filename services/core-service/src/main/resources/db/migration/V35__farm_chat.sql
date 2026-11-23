CREATE TABLE farm_chat_conversations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    created_by UUID NOT NULL REFERENCES users(id),
    conversation_type VARCHAR(16) NOT NULL
        CHECK (conversation_type IN ('DIRECT', 'GROUP')),
    title VARCHAR(160),
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status = 'ACTIVE'),
    direct_pair_key VARCHAR(80),
    last_sequence BIGINT NOT NULL DEFAULT 0 CHECK (last_sequence >= 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((conversation_type = 'DIRECT'
            AND (title IS NULL OR length(btrim(title)) = 0)
            AND direct_pair_key IS NOT NULL)
        OR (conversation_type = 'GROUP'
            AND length(btrim(title)) BETWEEN 1 AND 160
            AND direct_pair_key IS NULL))
);

CREATE UNIQUE INDEX uq_farm_chat_direct_pair
    ON farm_chat_conversations(farm_id, direct_pair_key)
    WHERE conversation_type = 'DIRECT';
CREATE INDEX idx_farm_chat_conversations_list
    ON farm_chat_conversations(farm_id, updated_at DESC, id DESC);

CREATE TABLE farm_chat_members (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES farm_chat_conversations(id),
    membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    joined_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (conversation_id, membership_id)
);
CREATE INDEX idx_farm_chat_members_lookup
    ON farm_chat_members(membership_id, conversation_id);
CREATE INDEX idx_farm_chat_members_list
    ON farm_chat_members(conversation_id, membership_id);

CREATE TABLE farm_chat_messages (
    id UUID PRIMARY KEY,
    conversation_id UUID NOT NULL REFERENCES farm_chat_conversations(id),
    sender_membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    content TEXT NOT NULL CHECK (length(btrim(content)) BETWEEN 1 AND 10000),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    command_key VARCHAR(128) NOT NULL CHECK (length(btrim(command_key)) > 0),
    sent_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    message_status VARCHAR(16) NOT NULL DEFAULT 'SENT'
        CHECK (message_status = 'SENT'),
    UNIQUE (conversation_id, sequence),
    UNIQUE (conversation_id, sender_membership_id, command_key)
);
CREATE INDEX idx_farm_chat_messages_history
    ON farm_chat_messages(conversation_id, sequence ASC);
