-- Expand only. No inferred provider timezone, payment, credit grant or source conversion.
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT uq_upgrade_payment_proof
    UNIQUE(id,payment_event_id,subscription_order_id,farm_id);
ALTER TABLE subscription_upgrade_applications
    DROP CONSTRAINT subscription_upgrade_applications_funding_kind_check,
    DROP CONSTRAINT subscription_upgrade_applications_cash_paid_vnd_check,
    ADD COLUMN source_settlement_id UUID UNIQUE,
    ADD COLUMN source_payment_event_id UUID UNIQUE,
    ADD COLUMN provider_paid_at TIMESTAMPTZ,
    ADD COLUMN provider_raw_time VARCHAR(64),
    ADD COLUMN payment_time_zone VARCHAR(128),
    ADD CONSTRAINT fk_upgrade_payment_proof FOREIGN KEY(source_settlement_id,source_payment_event_id,order_id,farm_id)
        REFERENCES subscription_payment_settlements(id,payment_event_id,subscription_order_id,farm_id),
    ADD CONSTRAINT ck_upgrade_application_funding CHECK (
        (funding_kind='CREDIT' AND cash_paid_vnd=0 AND source_settlement_id IS NULL
            AND source_payment_event_id IS NULL AND provider_paid_at IS NULL
            AND provider_raw_time IS NULL AND payment_time_zone IS NULL)
        OR (funding_kind='CASH' AND cash_paid_vnd>0 AND source_settlement_id IS NOT NULL
            AND source_payment_event_id IS NOT NULL AND provider_paid_at IS NOT NULL
            AND provider_paid_at<=effective_at AND provider_raw_time IS NOT NULL
            AND length(provider_raw_time)>0 AND payment_time_zone IS NOT NULL AND length(payment_time_zone)>0));
