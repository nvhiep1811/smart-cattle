-- A separate durable retry journal never changes the provider evidence or purchase lock.
-- OPERATOR_NEEDED parks automation, not the underlying paid entitlement obligation.
CREATE TABLE subscription_payment_recovery (
    kind VARCHAR(32) NOT NULL CHECK (kind IN ('RECONCILIATION','SETTLEMENT')),
    subscription_order_id UUID NOT NULL REFERENCES subscription_orders(id),
    state VARCHAR(32) NOT NULL CHECK (state IN ('READY','LEASED','COMPLETE','OPERATOR_NEEDED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    total_attempt_count BIGINT NOT NULL DEFAULT 0 CHECK (total_attempt_count >= attempt_count),
    next_attempt_at TIMESTAMPTZ,
    lease_token UUID,
    lease_until TIMESTAMPTZ,
    last_error VARCHAR(500),
    version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (kind,subscription_order_id),
    CHECK ((state='LEASED' AND lease_token IS NOT NULL AND lease_until IS NOT NULL)
        OR (state<>'LEASED' AND lease_token IS NULL AND lease_until IS NULL)),
    CHECK ((state IN ('READY','LEASED') AND next_attempt_at IS NOT NULL)
        OR (state IN ('COMPLETE','OPERATOR_NEEDED') AND next_attempt_at IS NULL))
);
CREATE INDEX idx_payment_recovery_due ON subscription_payment_recovery(kind,next_attempt_at,subscription_order_id)
    WHERE state IN ('READY','LEASED');
CREATE INDEX idx_payment_recovery_operator ON subscription_payment_recovery(kind,updated_at,subscription_order_id)
    WHERE state='OPERATOR_NEEDED';
CREATE INDEX idx_payment_reconciliation_candidates ON subscription_orders(dispatched_at,id)
    WHERE status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED')
      AND dispatch_token IS NOT NULL AND checkout_resolved_at IS NULL AND settlement_applied_at IS NULL;

CREATE TABLE subscription_payment_recovery_audit (
    id UUID PRIMARY KEY,
    kind VARCHAR(32) NOT NULL,
    subscription_order_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    previous_version BIGINT NOT NULL,
    previous_attempt_count INTEGER NOT NULL,
    reason VARCHAR(500) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (kind,subscription_order_id) REFERENCES subscription_payment_recovery(kind,subscription_order_id)
);
