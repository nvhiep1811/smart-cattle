CREATE TABLE support_ticket_messages (
    id UUID PRIMARY KEY,
    ticket_id UUID NOT NULL REFERENCES support_tickets(id),
    sender_user_id UUID NOT NULL REFERENCES users(id),
    content VARCHAR(10000) NOT NULL CHECK (length(btrim(content)) > 0),
    command_key VARCHAR(128) NOT NULL CHECK (length(btrim(command_key)) > 0),
    sequence BIGINT NOT NULL CHECK (sequence > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE(ticket_id, sender_user_id, command_key),
    UNIQUE(ticket_id, sequence)
);

ALTER TABLE support_ticket_audit_logs
    DROP CONSTRAINT support_ticket_audit_logs_action_check,
    DROP CONSTRAINT support_ticket_audit_logs_ticket_id_action_key,
    ADD COLUMN from_version BIGINT,
    ADD COLUMN to_version BIGINT,
    ADD COLUMN detail JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD CONSTRAINT support_ticket_audit_action CHECK (action IN ('CREATE','REPLY','ASSIGN','CHANGE_STATUS')),
    ADD CONSTRAINT support_ticket_audit_version CHECK (
        (action='CREATE' AND from_version IS NULL AND to_version IS NULL) OR
        (action<>'CREATE' AND from_version IS NOT NULL AND to_version IS NOT NULL AND from_version>=0 AND to_version=from_version+1)),
    ADD CONSTRAINT support_ticket_audit_detail CHECK (jsonb_typeof(detail)='object');
CREATE UNIQUE INDEX idx_support_ticket_audit_create ON support_ticket_audit_logs(ticket_id) WHERE action='CREATE';
CREATE UNIQUE INDEX idx_support_ticket_audit_version ON support_ticket_audit_logs(ticket_id,to_version) WHERE to_version IS NOT NULL;
