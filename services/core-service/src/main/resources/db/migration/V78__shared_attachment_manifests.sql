-- Additive metadata foundation only: no migration performs storage/network work.
CREATE UNIQUE INDEX uq_attachment_chat_farm ON farm_chat_conversations(id, farm_id);
CREATE UNIQUE INDEX uq_attachment_support_farm ON support_conversations(id, farm_id);

CREATE TABLE attachment_drafts (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    uploader_id UUID NOT NULL REFERENCES users(id),
    purpose VARCHAR(40) NOT NULL CHECK (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE')),
    consumed_at TIMESTAMPTZ,
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, farm_id, uploader_id, purpose)
);
CREATE INDEX idx_attachment_drafts_owner ON attachment_drafts(farm_id, uploader_id, expires_at) WHERE consumed_at IS NULL;

CREATE TABLE attachments (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    uploader_id UUID NOT NULL REFERENCES users(id),
    purpose VARCHAR(40) NOT NULL CHECK (purpose IN ('FARM_CHAT_MESSAGE','SUPPORT_CONVERSATION_MESSAGE','SUPPORT_TICKET_MESSAGE',
        'SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE','VACCINATION_EVIDENCE')),
    chat_conversation_id UUID,
    support_conversation_id UUID,
    support_ticket_id UUID,
    draft_id UUID,
    file_name VARCHAR(180) NOT NULL CHECK (length(btrim(file_name)) > 0),
    declared_media_type VARCHAR(40) NOT NULL CHECK (declared_media_type IN ('image/jpeg','image/png','application/pdf')),
    verified_media_type VARCHAR(40) CHECK (verified_media_type IN ('image/jpeg','image/png','application/pdf')),
    expected_bytes BIGINT NOT NULL CHECK (expected_bytes BETWEEN 1 AND 10485760),
    actual_bytes BIGINT CHECK (actual_bytes > 0 AND actual_bytes <= expected_bytes),
    sha256 CHAR(64) CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    state VARCHAR(24) NOT NULL DEFAULT 'PENDING_UPLOAD' CHECK (state IN
        ('PENDING_UPLOAD','UPLOADING','QUARANTINED','READY','BOUND','REJECTED','EXPIRED','CANCELLED','DELETE_PENDING','DELETED')),
    reserved_bytes BIGINT NOT NULL CHECK (reserved_bytes >= 0 AND reserved_bytes <= expected_bytes),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (id, farm_id),
    FOREIGN KEY (chat_conversation_id, farm_id) REFERENCES farm_chat_conversations(id, farm_id),
    FOREIGN KEY (support_conversation_id, farm_id) REFERENCES support_conversations(id, farm_id),
    FOREIGN KEY (support_ticket_id, farm_id) REFERENCES support_tickets(id, farm_id),
    FOREIGN KEY (draft_id, farm_id, uploader_id, purpose) REFERENCES attachment_drafts(id, farm_id, uploader_id, purpose),
    CHECK ((state='DELETED') = (reserved_bytes=0)),
    CHECK (declared_media_type='application/pdf' OR expected_bytes<=5242880),
    CHECK (
        (purpose='FARM_CHAT_MESSAGE' AND chat_conversation_id IS NOT NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL)
        OR (purpose='SUPPORT_CONVERSATION_MESSAGE' AND support_conversation_id IS NOT NULL AND chat_conversation_id IS NULL AND support_ticket_id IS NULL AND draft_id IS NULL)
        OR (purpose='SUPPORT_TICKET_MESSAGE' AND support_ticket_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND draft_id IS NULL)
        OR (purpose IN ('SUPPORT_CONVERSATION_CREATE','SUPPORT_TICKET_CREATE') AND draft_id IS NOT NULL AND chat_conversation_id IS NULL AND support_conversation_id IS NULL AND support_ticket_id IS NULL)
    )
);
CREATE INDEX idx_attachments_unbound ON attachments(farm_id, uploader_id) WHERE state NOT IN ('BOUND','DELETED');
CREATE INDEX idx_attachments_expiry ON attachments(expires_at, id) WHERE state NOT IN ('BOUND','DELETED');

CREATE TABLE attachment_upload_attempts (
    id UUID PRIMARY KEY,
    attachment_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('CLAIMED','WRITING','UNKNOWN','STORED','FENCED','DELETED')),
    fence BIGINT NOT NULL DEFAULT 0 CHECK (fence>=0),
    lease_until TIMESTAMPTZ,
    writer_closed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (attachment_id, farm_id) REFERENCES attachments(id, farm_id)
);
CREATE UNIQUE INDEX uq_attachment_open_writer ON attachment_upload_attempts(attachment_id)
    WHERE status IN ('CLAIMED','WRITING','UNKNOWN');

CREATE TABLE attachment_capacity (
    scope VARCHAR(10) NOT NULL CHECK (scope IN ('GLOBAL','FARM')),
    scope_id UUID NOT NULL,
    farm_id UUID REFERENCES farms(id),
    reserved_bytes BIGINT NOT NULL DEFAULT 0 CHECK (reserved_bytes>=0),
    PRIMARY KEY (scope, scope_id),
    CHECK ((scope='GLOBAL' AND farm_id IS NULL AND scope_id='00000000-0000-0000-0000-000000000000')
        OR (scope='FARM' AND farm_id IS NOT NULL AND scope_id=farm_id))
);
INSERT INTO attachment_capacity(scope,scope_id) VALUES ('GLOBAL','00000000-0000-0000-0000-000000000000');

CREATE TABLE attachment_command_receipts (
    farm_id UUID NOT NULL REFERENCES farms(id),
    actor_id UUID NOT NULL REFERENCES users(id),
    operation VARCHAR(10) NOT NULL CHECK (operation IN ('DRAFT','INTENT')),
    command_key VARCHAR(128) NOT NULL CHECK (length(btrim(command_key))>0),
    request_hash CHAR(64) NOT NULL CHECK (request_hash ~ '^[0-9a-f]{64}$'),
    attachment_id UUID,
    draft_id UUID REFERENCES attachment_drafts(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (farm_id, actor_id, operation, command_key),
    FOREIGN KEY (attachment_id, farm_id) REFERENCES attachments(id, farm_id),
    CHECK ((operation='INTENT' AND attachment_id IS NOT NULL AND draft_id IS NULL)
        OR (operation='DRAFT' AND draft_id IS NOT NULL AND attachment_id IS NULL))
);
