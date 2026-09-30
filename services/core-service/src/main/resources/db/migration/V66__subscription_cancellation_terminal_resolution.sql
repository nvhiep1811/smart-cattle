-- A CHECK expression that evaluates to UNKNOWN accepts the row in PostgreSQL.
-- Keep V57 intact and make terminal fields explicitly non-null on upgrade.
ALTER TABLE farm_subscription_cancellations
    ADD CONSTRAINT ck_subscription_cancellation_terminal_fields
    CHECK (status = 'SCHEDULED' OR (resolved_at IS NOT NULL AND resolution IS NOT NULL));
