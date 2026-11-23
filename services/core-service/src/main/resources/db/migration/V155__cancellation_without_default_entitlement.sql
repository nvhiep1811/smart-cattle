-- Preserve terminal-state non-null checks while distinguishing cancellation without a Free allocation.
ALTER TABLE farm_subscription_cancellations DROP CONSTRAINT farm_subscription_cancellations_resolution_check;
ALTER TABLE farm_subscription_cancellations DROP CONSTRAINT farm_subscription_cancellations_check;
ALTER TABLE farm_subscription_cancellations ADD CONSTRAINT ck_subscription_cancellation_resolution
    CHECK (resolution IN ('DEFAULT_ENROLLED','SUBSCRIPTION_ENDED','PAYMENT_APPLIED','BASIS_CHANGED'));
ALTER TABLE farm_subscription_cancellations ADD CONSTRAINT ck_subscription_cancellation_lifecycle
    CHECK ((status='SCHEDULED' AND resolved_at IS NULL AND resolution IS NULL)
        OR (status='APPLIED' AND resolved_at IS NOT NULL AND resolution IN ('DEFAULT_ENROLLED','SUBSCRIPTION_ENDED'))
        OR (status='SUPERSEDED' AND resolved_at IS NOT NULL AND resolution IN ('PAYMENT_APPLIED','BASIS_CHANGED')));
