CREATE TABLE subscription_payment_events (
    id UUID PRIMARY KEY,
    provider_channel VARCHAR(128) NOT NULL,
    event_hash CHAR(64) NOT NULL,
    provider_order_code BIGINT NOT NULL CHECK (provider_order_code BETWEEN 1 AND 9007199254740991),
    payment_link_id VARCHAR(128) NOT NULL,
    provider_reference VARCHAR(128) NOT NULL,
    amount BIGINT NOT NULL CHECK (amount > 0 AND amount <= 9007199254740991),
    currency VARCHAR(16) NOT NULL,
    provider_code VARCHAR(32) NOT NULL,
    provider_success BOOLEAN NOT NULL,
    transaction_date_time VARCHAR(64),
    received_at TIMESTAMPTZ NOT NULL,
    state VARCHAR(32) NOT NULL CHECK (state IN ('UNMATCHED','REJECTED','VERIFIED','APPLIED')),
    subscription_order_id UUID REFERENCES subscription_orders(id),
    rejection_reason VARCHAR(256),
    processed_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_subscription_payment_event_hash
    ON subscription_payment_events(provider_channel,event_hash);
CREATE UNIQUE INDEX uq_subscription_payment_event_reference
    ON subscription_payment_events(provider_channel,provider_reference);
CREATE INDEX idx_subscription_payment_events_order
    ON subscription_payment_events(provider_channel,provider_order_code,state);

CREATE TABLE subscription_payment_settlements (
    id UUID PRIMARY KEY,
    subscription_order_id UUID NOT NULL UNIQUE REFERENCES subscription_orders(id),
    payment_event_id UUID NOT NULL UNIQUE REFERENCES subscription_payment_events(id),
    farm_id UUID NOT NULL REFERENCES farms(id),
    status VARCHAR(32) NOT NULL CHECK (status IN ('VERIFIED_PENDING_APPLY','APPLIED','RETRYABLE','REJECTED')),
    expected_amount BIGINT NOT NULL CHECK (expected_amount > 0),
    paid_amount BIGINT NOT NULL CHECK (paid_amount > 0),
    currency VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    applied_at TIMESTAMPTZ,
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    last_error VARCHAR(500)
);
CREATE INDEX idx_subscription_payment_settlements_pending
    ON subscription_payment_settlements(status,created_at);
