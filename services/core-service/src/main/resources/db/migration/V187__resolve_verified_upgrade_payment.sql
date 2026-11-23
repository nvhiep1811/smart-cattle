-- Expand only. Existing requests and provider evidence are not applied, credited or refunded by migration.
ALTER TABLE subscription_payment_resolutions DROP CONSTRAINT subscription_payment_resolutions_state_check;
ALTER TABLE subscription_payment_resolutions ADD CONSTRAINT subscription_payment_resolutions_state_check
    CHECK(state IN ('REQUESTED','CREDITED','REFUND_APPROVED','REFUND_RECORDED')),
    ADD CONSTRAINT uq_resolution_amount UNIQUE(id,farm_id,paid_amount_vnd);
ALTER TABLE subscription_payment_resolution_choices ADD CONSTRAINT uq_resolution_choice_kind UNIQUE(resolution_id,version,choice);

ALTER TABLE subscription_credit_journal ADD COLUMN payment_resolution_id UUID UNIQUE,
    ADD CONSTRAINT fk_paid_resolution_credit FOREIGN KEY(payment_resolution_id,farm_id,delta_vnd)
        REFERENCES subscription_payment_resolutions(id,farm_id,paid_amount_vnd),
    ADD CONSTRAINT uq_paid_resolution_credit_entry UNIQUE(id,payment_resolution_id,farm_id,delta_vnd);
ALTER TABLE subscription_credit_journal DROP CONSTRAINT subscription_credit_journal_kind_check;
ALTER TABLE subscription_credit_journal ADD CONSTRAINT subscription_credit_journal_kind_check
    CHECK(kind IN ('CONVERSION','CHARGE','REVERSAL','DELAY','PAID_RESOLUTION'));
ALTER TABLE subscription_credit_journal DROP CONSTRAINT subscription_credit_journal_check;
ALTER TABLE subscription_credit_journal ADD CONSTRAINT subscription_credit_journal_check CHECK (
    (kind='PAID_RESOLUTION' AND delta_vnd>0 AND payment_resolution_id IS NOT NULL AND source_term_id IS NULL
        AND reservation_id IS NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NULL)
    OR (payment_resolution_id IS NULL AND (
        (kind='CONVERSION' AND delta_vnd>=0 AND source_term_id IS NOT NULL
            AND reservation_id IS NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NULL)
        OR (kind='CHARGE' AND delta_vnd<=0 AND source_term_id IS NULL
            AND reservation_id IS NOT NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NULL)
        OR (kind='REVERSAL' AND source_term_id IS NULL AND reservation_id IS NULL
            AND reverses_entry_id IS NOT NULL AND adjustment_quote_id IS NULL)
        OR (kind='DELAY' AND delta_vnd>0 AND source_term_id IS NULL
            AND reservation_id IS NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NOT NULL))));

CREATE TABLE subscription_payment_resolution_actions (
    resolution_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    choice_version BIGINT NOT NULL,
    choice VARCHAR(20) NOT NULL,
    step SMALLINT NOT NULL,
    outcome VARCHAR(24) NOT NULL,
    paid_amount_vnd BIGINT NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    idempotency_key VARCHAR(128) NOT NULL CHECK(length(idempotency_key)>0),
    request_fingerprint CHAR(64) NOT NULL CHECK(request_fingerprint ~ '^[a-f0-9]{64}$'),
    evidence_reference VARCHAR(120) NOT NULL CHECK(evidence_reference ~ '^[A-Za-z0-9._:-]{3,120}$'),
    reason VARCHAR(500),
    credit_entry_id UUID UNIQUE,
    recorded_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY(resolution_id,step),
    FOREIGN KEY(resolution_id,farm_id,paid_amount_vnd) REFERENCES subscription_payment_resolutions(id,farm_id,paid_amount_vnd),
    FOREIGN KEY(resolution_id,choice_version,choice) REFERENCES subscription_payment_resolution_choices(resolution_id,version,choice),
    FOREIGN KEY(credit_entry_id,resolution_id,farm_id,paid_amount_vnd)
        REFERENCES subscription_credit_journal(id,payment_resolution_id,farm_id,delta_vnd),
    CHECK ((step=1 AND reason IS NOT NULL AND length(btrim(reason))>0 AND (
            (outcome='CREDITED' AND choice='FARM_CREDIT' AND credit_entry_id IS NOT NULL)
            OR (outcome='REFUND_APPROVED' AND choice='MANUAL_REFUND' AND credit_entry_id IS NULL)))
        OR (step=2 AND outcome='REFUND_RECORDED' AND choice='MANUAL_REFUND' AND credit_entry_id IS NULL AND reason IS NULL))
);
CREATE UNIQUE INDEX uq_paid_resolution_refund_reference ON subscription_payment_resolution_actions(lower(evidence_reference))
    WHERE step=2;
CREATE TRIGGER payment_resolution_action_immutable BEFORE UPDATE OR DELETE ON subscription_payment_resolution_actions
    FOR EACH ROW EXECUTE FUNCTION reject_payment_resolution_history_mutation();

CREATE OR REPLACE FUNCTION protect_payment_resolution_binding() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='DELETE' OR ROW(NEW.id,NEW.farm_id,NEW.order_id,NEW.quote_id,NEW.settlement_id,NEW.payment_event_id,
            NEW.paid_amount_vnd,NEW.currency,NEW.source_fingerprint,NEW.created_at)
        IS DISTINCT FROM ROW(OLD.id,OLD.farm_id,OLD.order_id,OLD.quote_id,OLD.settlement_id,OLD.payment_event_id,
            OLD.paid_amount_vnd,OLD.currency,OLD.source_fingerprint,OLD.created_at) THEN
        RAISE EXCEPTION 'Payment resolution binding is immutable';
    END IF;
    IF OLD.state='REQUESTED' AND NEW.state='REQUESTED' AND NEW.current_version=OLD.current_version+1 THEN
        RETURN NEW;
    END IF;
    IF NEW.current_version=OLD.current_version AND (
        (OLD.state='REQUESTED' AND NEW.state IN ('CREDITED','REFUND_APPROVED'))
        OR (OLD.state='REFUND_APPROVED' AND NEW.state='REFUND_RECORDED'))
        AND EXISTS(SELECT 1 FROM subscription_payment_resolution_actions a
            WHERE a.resolution_id=OLD.id AND a.choice_version=OLD.current_version AND a.outcome=NEW.state) THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'Payment resolution requires its exact current choice and immutable operator action';
END;
$$;

ALTER TABLE subscription_orders DROP CONSTRAINT subscription_orders_status_check,
    DROP CONSTRAINT subscription_dispatch_binding;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_orders_status_check
    CHECK(status IN ('PREPARED','EXPIRED','CREATING','PENDING','RECONCILIATION_REQUIRED','CREDIT_APPLIED','PAYMENT_RESOLVED')),
    ADD CONSTRAINT ck_order_resolved_without_entitlement
        CHECK(status<>'PAYMENT_RESOLVED' OR (operation='UPGRADE' AND settlement_applied_at IS NULL AND payable_vnd>0)),
    ADD CONSTRAINT subscription_dispatch_binding CHECK (
        ((status IN ('PREPARED','EXPIRED') OR (status='CREDIT_APPLIED' AND operation='UPGRADE' AND settlement_applied_at IS NOT NULL))
            AND provider_order_code IS NULL AND provider_channel IS NULL AND dispatch_token IS NULL
            AND dispatched_at IS NULL AND provider_request IS NULL AND provider_link IS NULL)
        OR (status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED','PAYMENT_RESOLVED') AND provider_order_code IS NOT NULL
            AND provider_order_code BETWEEN 1 AND 9007199254740991 AND provider_channel IS NOT NULL
            AND length(provider_channel)>0 AND dispatch_token IS NOT NULL AND dispatched_at IS NOT NULL
            AND provider_request IS NOT NULL AND jsonb_typeof(provider_request)='object'
            AND (provider_link IS NULL OR jsonb_typeof(provider_link)='object')
            AND (status<>'PENDING' OR provider_link IS NOT NULL)));
ALTER TABLE subscription_upgrade_quotes DROP CONSTRAINT subscription_upgrade_quotes_status_check;
ALTER TABLE subscription_upgrade_quotes ADD CONSTRAINT subscription_upgrade_quotes_status_check
    CHECK(status IN ('PREPARED','CHECKOUT','APPLIED','EXPIRED','CANCELLED','REQUIRES_RECONCILIATION','RESOLVED'));
ALTER TABLE subscription_payment_settlements DROP CONSTRAINT subscription_payment_settlements_status_check;
ALTER TABLE subscription_payment_settlements ADD CONSTRAINT subscription_payment_settlements_status_check
    CHECK(status IN ('VERIFIED_PENDING_APPLY','APPLIED','RETRYABLE','REJECTED','REQUIRES_RECONCILIATION','RESOLVED_WITHOUT_APPLICATION'));
