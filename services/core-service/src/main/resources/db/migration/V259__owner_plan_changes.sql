-- Scheduled changes are purchase choices for the next renewal. They confer no entitlement.
CREATE TABLE owner_plan_scheduled_changes (
    id UUID PRIMARY KEY,
    basis_term_id UUID NOT NULL REFERENCES owner_plan_terms(id),
    target_plan_id UUID NOT NULL REFERENCES service_plans(id),
    herd_size INT NOT NULL CHECK (herd_size BETWEEN 1 AND 1000),
    created_at TIMESTAMPTZ NOT NULL,
    cancelled_at TIMESTAMPTZ,
    consumed_by_order_id UUID UNIQUE REFERENCES subscription_orders(id),
    CHECK (cancelled_at IS NULL OR consumed_by_order_id IS NULL)
);
CREATE UNIQUE INDEX uq_owner_plan_pending_change ON owner_plan_scheduled_changes(basis_term_id)
    WHERE cancelled_at IS NULL AND consumed_by_order_id IS NULL;

ALTER TABLE owner_term_renewal_orders ADD COLUMN scheduled_change_id UUID REFERENCES owner_plan_scheduled_changes(id);

-- The ordinary order offer holds the cash due. The new term records its annual rate.
CREATE TABLE owner_term_upgrade_orders (
    subscription_order_id UUID PRIMARY KEY REFERENCES subscription_orders(id) ON DELETE CASCADE,
    basis_term_id UUID NOT NULL REFERENCES owner_plan_terms(id),
    annual_price_vnd BIGINT NOT NULL CHECK (annual_price_vnd BETWEEN 1 AND 999999999999)
);

ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_entitlement_policy;
ALTER TABLE subscription_orders ADD CONSTRAINT ck_order_entitlement_policy CHECK (
    (entitlement_policy_origin = 'EXPLICIT' AND entitlement_policy_snapshot IS NOT NULL
        AND entitlement_policy_revision IS NOT NULL AND entitlement_policy_revision > 0
        AND (subscription_entitlement_policy_valid(entitlement_policy_snapshot)
            OR (owner_user_id IS NOT NULL AND owner_user_id = actor_id
                AND subscription_owner_purchase_policy_valid(entitlement_policy_snapshot, herd_size)
                AND (operation = 'PURCHASE'
                    OR (operation IN ('RENEW','CHANGE') AND basis_subscription_id IS NULL AND basis_expires_at IS NOT NULL)))))
    OR (entitlement_policy_origin IN ('UNCONFIGURED','LEGACY_COMPAT')
        AND entitlement_policy_snapshot IS NULL AND entitlement_policy_revision IS NULL)
);
