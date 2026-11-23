ALTER TABLE notification_deliveries ADD COLUMN destinations_bound_at TIMESTAMPTZ;

CREATE TABLE notification_push_deliveries (
    id UUID PRIMARY KEY,
    delivery_id UUID NOT NULL REFERENCES notification_deliveries(id),
    installation_id UUID NOT NULL REFERENCES notification_installations(id),
    binding_generation BIGINT NOT NULL CHECK (binding_generation>0),
    token_fingerprint BYTEA NOT NULL CHECK (octet_length(token_fingerprint)=32),
    state VARCHAR(20) NOT NULL CHECK (state IN ('PENDING','LEASED','HANDED_OFF','RECEIPT_OK','FAILED','EXPIRED','CANCELLED','RECEIPT_UNKNOWN')),
    send_attempts INTEGER NOT NULL DEFAULT 0 CHECK (send_attempts>=0),
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_failure VARCHAR(40) NOT NULL DEFAULT 'NONE',
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    UNIQUE(delivery_id,installation_id),
    CHECK ((state='LEASED')=(lease_token IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK ((lease_token IS NULL)=(lease_until IS NULL))
);
CREATE INDEX idx_notification_push_due ON notification_push_deliveries(next_attempt_at,id) WHERE state IN ('PENDING','LEASED');

CREATE TABLE notification_push_tickets (
    id UUID PRIMARY KEY,
    push_delivery_id UUID NOT NULL REFERENCES notification_push_deliveries(id),
    send_sequence INTEGER NOT NULL CHECK (send_sequence>0),
    provider_receipt_id VARCHAR(256) NOT NULL UNIQUE,
    state VARCHAR(12) NOT NULL CHECK (state IN ('PENDING','LEASED','OK','ERROR','UNKNOWN','CANCELLED')),
    poll_attempts INTEGER NOT NULL DEFAULT 0 CHECK (poll_attempts>=0),
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    next_poll_at TIMESTAMPTZ NOT NULL,
    handed_off_at TIMESTAMPTZ NOT NULL,
    receipt_deadline TIMESTAMPTZ NOT NULL CHECK (receipt_deadline>handed_off_at),
    last_failure VARCHAR(40) NOT NULL DEFAULT 'NONE',
    UNIQUE(push_delivery_id,send_sequence),
    CHECK ((state='LEASED')=(lease_token IS NOT NULL AND lease_until IS NOT NULL)),
    CHECK ((lease_token IS NULL)=(lease_until IS NULL))
);
CREATE INDEX idx_notification_push_receipts_due ON notification_push_tickets(next_poll_at,id) WHERE state IN ('PENDING','LEASED');
