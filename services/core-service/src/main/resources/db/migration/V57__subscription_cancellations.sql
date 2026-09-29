ALTER TABLE farm_subscriptions ADD CONSTRAINT uq_subscription_farm_id UNIQUE (farm_id,id);

CREATE TABLE farm_subscription_cancellations (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    subscription_id UUID NOT NULL,
    requested_by UUID NOT NULL REFERENCES users(id),
    effective_at TIMESTAMPTZ NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('SCHEDULED','APPLIED','SUPERSEDED')),
    resolved_at TIMESTAMPTZ,
    resolution VARCHAR(40) CHECK (resolution IN ('DEFAULT_ENROLLED','PAYMENT_APPLIED','BASIS_CHANGED')),
    FOREIGN KEY (farm_id,subscription_id) REFERENCES farm_subscriptions(farm_id,id),
    CHECK ((status='SCHEDULED' AND resolved_at IS NULL AND resolution IS NULL)
        OR (status='APPLIED' AND resolved_at IS NOT NULL AND resolution='DEFAULT_ENROLLED')
        OR (status='SUPERSEDED' AND resolved_at IS NOT NULL AND resolution IN ('PAYMENT_APPLIED','BASIS_CHANGED')))
);
CREATE UNIQUE INDEX uq_farm_subscription_cancellation_pending
    ON farm_subscription_cancellations(farm_id) WHERE status='SCHEDULED';
CREATE INDEX idx_subscription_cancellation_due
    ON farm_subscription_cancellations(effective_at,id) WHERE status='SCHEDULED';
CREATE INDEX idx_subscription_cancellation_history
    ON farm_subscription_cancellations(farm_id,requested_at DESC,id DESC);
