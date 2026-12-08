-- Bind each account renewal order to the term whose expiry it extends.
CREATE TABLE owner_term_renewal_orders (
    subscription_order_id UUID PRIMARY KEY REFERENCES subscription_orders(id) ON DELETE CASCADE,
    basis_term_id UUID NOT NULL REFERENCES owner_plan_terms(id)
);
CREATE INDEX idx_owner_term_renewal_basis ON owner_term_renewal_orders(basis_term_id);

ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_entitlement_policy;
ALTER TABLE subscription_orders ADD CONSTRAINT ck_order_entitlement_policy CHECK (
    (entitlement_policy_origin = 'EXPLICIT' AND entitlement_policy_snapshot IS NOT NULL
        AND entitlement_policy_revision IS NOT NULL AND entitlement_policy_revision > 0
        AND (subscription_entitlement_policy_valid(entitlement_policy_snapshot)
            OR (owner_user_id IS NOT NULL AND owner_user_id = actor_id
                AND subscription_owner_purchase_policy_valid(entitlement_policy_snapshot, herd_size)
                AND (operation = 'PURCHASE'
                    OR (operation = 'RENEW' AND basis_subscription_id IS NULL AND basis_expires_at IS NOT NULL)))))
    OR (entitlement_policy_origin IN ('UNCONFIGURED','LEGACY_COMPAT')
        AND entitlement_policy_snapshot IS NULL AND entitlement_policy_revision IS NULL)
);
