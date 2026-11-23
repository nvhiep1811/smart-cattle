-- Original bought intervals and provider payments remain historical evidence.
ALTER TABLE subscription_orders DROP CONSTRAINT subscription_orders_operation_check;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_orders_operation_check
    CHECK (operation IN ('PURCHASE','RENEW','CHANGE','UPGRADE'));
ALTER TABLE subscription_orders DROP CONSTRAINT subscription_orders_status_check;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_orders_status_check
    CHECK (status IN ('PREPARED','EXPIRED','CREATING','PENDING','RECONCILIATION_REQUIRED','CREDIT_APPLIED'));
ALTER TABLE subscription_orders DROP CONSTRAINT subscription_dispatch_binding;
ALTER TABLE subscription_orders ADD CONSTRAINT subscription_dispatch_binding CHECK (
    ((status IN ('PREPARED','EXPIRED') OR (status='CREDIT_APPLIED' AND operation='UPGRADE' AND settlement_applied_at IS NOT NULL))
        AND provider_order_code IS NULL AND provider_channel IS NULL AND dispatch_token IS NULL
        AND dispatched_at IS NULL AND provider_request IS NULL AND provider_link IS NULL)
    OR (status IN ('CREATING','PENDING','RECONCILIATION_REQUIRED') AND provider_order_code IS NOT NULL
        AND provider_order_code BETWEEN 1 AND 9007199254740991 AND provider_channel IS NOT NULL
        AND length(provider_channel)>0 AND dispatch_token IS NOT NULL AND dispatched_at IS NOT NULL
        AND provider_request IS NOT NULL AND jsonb_typeof(provider_request)='object'
        AND (provider_link IS NULL OR jsonb_typeof(provider_link)='object')
        AND (status<>'PENDING' OR provider_link IS NOT NULL)));
ALTER TABLE farm_subscription_changes DROP CONSTRAINT farm_subscription_changes_status_check;
ALTER TABLE farm_subscription_changes ADD CONSTRAINT farm_subscription_changes_status_check
    CHECK (status IN ('SCHEDULED','APPLIED','RETRYABLE','CANCELLED','CONVERTED'));
ALTER TABLE subscription_upgrade_quotes ADD CONSTRAINT uq_upgrade_quote_farm UNIQUE(id,farm_id);
ALTER TABLE subscription_orders ADD COLUMN upgrade_quote_id UUID UNIQUE,
    ADD COLUMN payable_vnd BIGINT CHECK(payable_vnd>=0),
    ADD CONSTRAINT fk_order_upgrade_quote FOREIGN KEY(upgrade_quote_id,farm_id)
        REFERENCES subscription_upgrade_quotes(id,farm_id),
    ADD CONSTRAINT ck_credit_order_quote CHECK(status<>'CREDIT_APPLIED' OR (upgrade_quote_id IS NOT NULL AND payable_vnd=0));

ALTER TABLE farm_entitlement_terms ADD COLUMN converted_at TIMESTAMPTZ,
    ADD COLUMN converted_by_quote_id UUID,
    ADD CONSTRAINT fk_converted_term_quote FOREIGN KEY(converted_by_quote_id,farm_id)
        REFERENCES subscription_upgrade_quotes(id,farm_id),
    ADD CONSTRAINT ck_term_conversion_pair CHECK ((converted_at IS NULL)=(converted_by_quote_id IS NULL));

CREATE TABLE subscription_upgrade_applications (
    quote_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES users(id),
    order_id UUID NOT NULL UNIQUE,
    term_id UUID NOT NULL UNIQUE,
    target_plan_id UUID NOT NULL,
    funding_kind VARCHAR(16) NOT NULL CHECK(funding_kind='CREDIT'),
    cash_paid_vnd BIGINT NOT NULL CHECK(cash_paid_vnd=0),
    credit_charged_vnd BIGINT NOT NULL CHECK(credit_charged_vnd>=0),
    delay_credit_vnd BIGINT NOT NULL CHECK(delay_credit_vnd>=0),
    recognized_service_vnd BIGINT NOT NULL CHECK(recognized_service_vnd>=0),
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL CHECK(expires_at>effective_at),
    rounding_policy VARCHAR(32) NOT NULL CHECK(rounding_policy='AGGREGATE_HALF_UP_V1'),
    response_snapshot JSONB NOT NULL CHECK(jsonb_typeof(response_snapshot)='object' AND length(response_snapshot::text)<=65536),
    UNIQUE(quote_id,farm_id,order_id),
    FOREIGN KEY(quote_id,farm_id) REFERENCES subscription_upgrade_quotes(id,farm_id),
    FOREIGN KEY(farm_id,order_id,target_plan_id) REFERENCES subscription_orders(farm_id,id,plan_id),
    FOREIGN KEY(term_id,farm_id,order_id,target_plan_id)
        REFERENCES farm_entitlement_terms(id,farm_id,source_order_id,service_plan_id)
);
CREATE TRIGGER upgrade_application_immutable BEFORE UPDATE OR DELETE ON subscription_upgrade_applications
    FOR EACH ROW EXECUTE FUNCTION reject_monetary_basis_mutation();

ALTER TABLE subscription_monetary_segments ALTER COLUMN source_settlement_id DROP NOT NULL;
ALTER TABLE subscription_monetary_segments ADD COLUMN source_upgrade_quote_id UUID,
    ADD COLUMN pricing_effective_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_segment_pricing_anchor CHECK(pricing_effective_at IS NULL OR pricing_effective_at<=captured_effective_at),
    ADD CONSTRAINT ck_monetary_source_kind CHECK ((source_settlement_id IS NULL)<>(source_upgrade_quote_id IS NULL)),
    ADD CONSTRAINT ck_upgrade_pricing_anchor CHECK(source_upgrade_quote_id IS NULL OR pricing_effective_at IS NOT NULL),
    ADD CONSTRAINT fk_segment_upgrade_application FOREIGN KEY(source_upgrade_quote_id,farm_id,source_order_id)
        REFERENCES subscription_upgrade_applications(quote_id,farm_id,order_id);

CREATE FUNCTION protect_entitlement_conversion() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF OLD.converted_at IS NOT NULL AND NEW IS DISTINCT FROM OLD THEN
        RAISE EXCEPTION 'Converted coverage is immutable' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER entitlement_conversion_immutable BEFORE UPDATE ON farm_entitlement_terms
    FOR EACH ROW EXECUTE FUNCTION protect_entitlement_conversion();

ALTER TABLE subscription_credit_journal ADD COLUMN adjustment_quote_id UUID,
    ADD CONSTRAINT fk_delay_credit_quote FOREIGN KEY(adjustment_quote_id,farm_id)
        REFERENCES subscription_upgrade_quotes(id,farm_id);
ALTER TABLE subscription_credit_journal DROP CONSTRAINT subscription_credit_journal_kind_check;
ALTER TABLE subscription_credit_journal ADD CONSTRAINT subscription_credit_journal_kind_check
    CHECK(kind IN ('CONVERSION','CHARGE','REVERSAL','DELAY'));
ALTER TABLE subscription_credit_journal DROP CONSTRAINT subscription_credit_journal_check;
ALTER TABLE subscription_credit_journal ADD CONSTRAINT subscription_credit_journal_check CHECK (
    (kind='CONVERSION' AND delta_vnd>=0 AND source_term_id IS NOT NULL
        AND reservation_id IS NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NULL)
    OR (kind='CHARGE' AND delta_vnd<=0 AND source_term_id IS NULL
        AND reservation_id IS NOT NULL AND reverses_entry_id IS NULL AND adjustment_quote_id IS NULL)
    OR (kind='REVERSAL' AND source_term_id IS NULL AND reservation_id IS NULL
        AND reverses_entry_id IS NOT NULL AND adjustment_quote_id IS NULL)
    OR (kind='DELAY' AND delta_vnd>0 AND source_term_id IS NULL AND reservation_id IS NULL
        AND reverses_entry_id IS NULL AND adjustment_quote_id IS NOT NULL));
CREATE UNIQUE INDEX uq_upgrade_delay_credit ON subscription_credit_journal(adjustment_quote_id)
    WHERE adjustment_quote_id IS NOT NULL;
