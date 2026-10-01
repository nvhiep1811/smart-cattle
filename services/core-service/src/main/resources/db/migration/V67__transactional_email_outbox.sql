CREATE TABLE email_outbox (
    id UUID PRIMARY KEY,
    idempotency_key VARCHAR(200) NOT NULL UNIQUE,
    recipient VARCHAR(320) NOT NULL,
    template_id VARCHAR(80) NOT NULL,
    locale VARCHAR(16) NOT NULL,
    plain_variables JSONB NOT NULL DEFAULT '{}'::jsonb,
    secret_payload BYTEA,
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    lease_token UUID,
    leased_until TIMESTAMPTZ,
    expires_at TIMESTAMPTZ,
    sent_at TIMESTAMPTZ,
    error_code VARCHAR(64),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT email_outbox_status_check CHECK (status IN ('PENDING','SENDING','SENT','DEAD','CANCELED')),
    CONSTRAINT email_outbox_attempts_check CHECK (attempts >= 0),
    CONSTRAINT email_outbox_lease_check CHECK (
        (status = 'SENDING' AND lease_token IS NOT NULL AND leased_until IS NOT NULL)
        OR (status <> 'SENDING' AND lease_token IS NULL AND leased_until IS NULL)
    ),
    CONSTRAINT email_outbox_variables_size_check CHECK (octet_length(plain_variables::text) <= 8192),
    CONSTRAINT email_outbox_secret_size_check CHECK (secret_payload IS NULL OR octet_length(secret_payload) <= 8192)
);

CREATE INDEX email_outbox_due_idx ON email_outbox(next_attempt_at, id)
    WHERE status = 'PENDING';
CREATE INDEX email_outbox_lease_idx ON email_outbox(leased_until, id)
    WHERE status = 'SENDING';
CREATE INDEX email_outbox_expiry_idx ON email_outbox(expires_at, id)
    WHERE status IN ('PENDING','SENDING') AND expires_at IS NOT NULL;
