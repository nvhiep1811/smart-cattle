-- A provider-confirmed unpaid closure releases a hold, never grants credit or service.
ALTER TABLE subscription_upgrade_quotes ADD CONSTRAINT uq_upgrade_checkout_closure_binding
    UNIQUE(id,farm_id,checkout_order_id);

CREATE TABLE subscription_upgrade_checkout_closures (
    quote_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    order_id UUID NOT NULL UNIQUE,
    provider_channel VARCHAR(128) NOT NULL CHECK(length(provider_channel)>0),
    provider_order_code BIGINT NOT NULL CHECK(provider_order_code BETWEEN 1 AND 9007199254740991),
    dispatch_token UUID NOT NULL UNIQUE,
    provider_status VARCHAR(16) NOT NULL CHECK(provider_status IN ('CANCELLED','EXPIRED','FAILED')),
    expected_amount BIGINT NOT NULL CHECK(expected_amount BETWEEN 1 AND 9007199254740991),
    payment_link_id VARCHAR(128) NOT NULL CHECK(length(payment_link_id)>0),
    observed_at TIMESTAMPTZ NOT NULL,
    provider_observation JSONB NOT NULL CHECK(jsonb_typeof(provider_observation)='object' AND length(provider_observation::text)<=65536),
    closed_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(provider_channel,provider_order_code),
    FOREIGN KEY(quote_id,farm_id,order_id)
        REFERENCES subscription_upgrade_quotes(id,farm_id,checkout_order_id),
    CHECK ((provider_observation->>'status'=provider_status
        AND provider_observation->'orderCode'=to_jsonb(provider_order_code)
        AND provider_observation->'amount'=to_jsonb(expected_amount)
        AND provider_observation->>'paymentLinkId'=payment_link_id
        AND provider_observation->'amountPaid'='0'::jsonb
        AND provider_observation->'amountRemaining'=to_jsonb(expected_amount)) IS TRUE)
);
CREATE INDEX idx_upgrade_checkout_closure_farm ON subscription_upgrade_checkout_closures(farm_id,closed_at,quote_id);
CREATE TRIGGER upgrade_checkout_closure_immutable BEFORE UPDATE OR DELETE ON subscription_upgrade_checkout_closures
    FOR EACH ROW EXECUTE FUNCTION reject_monetary_basis_mutation();
