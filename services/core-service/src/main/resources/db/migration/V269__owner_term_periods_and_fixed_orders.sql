-- P3 additive schema: billing period (1m / 12m) and full-period price basis on owner_plan_terms,
-- fixed-period order support in subscription_orders (High 02), per-owner unresolved index,
-- nullable herd_size on scheduled changes and upgrade orders for v4 plans, and MRR-accurate owner_current_plan view.

ALTER TABLE owner_plan_terms
    ADD COLUMN billing_period_months SMALLINT NOT NULL DEFAULT 12
        CHECK (billing_period_months IN (1, 12)),
    ADD COLUMN full_period_price_vnd BIGINT
        CHECK (full_period_price_vnd IS NULL OR (full_period_price_vnd >= 0 AND full_period_price_vnd <= 999999999999));

UPDATE owner_plan_terms
SET full_period_price_vnd = price_vnd::bigint
WHERE full_period_price_vnd IS NULL;

ALTER TABLE subscription_orders
    ADD COLUMN billing_period_months SMALLINT
        CHECK (billing_period_months IS NULL OR billing_period_months IN (1, 12)),
    ADD COLUMN quoted_price_revision BIGINT
        CHECK (quoted_price_revision IS NULL OR quoted_price_revision >= 0);

-- High 02: allow v4 fixed-period owner orders (herd_size IS NULL, billing_period_months IN (1,12)) alongside legacy v3 orders.
ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_entitlement_policy;
ALTER TABLE subscription_orders ADD CONSTRAINT ck_order_entitlement_policy CHECK (
    (entitlement_policy_origin = 'EXPLICIT'
        AND entitlement_policy_snapshot IS NOT NULL
        AND entitlement_policy_revision IS NOT NULL AND entitlement_policy_revision > 0
        AND (subscription_entitlement_policy_valid(entitlement_policy_snapshot)
            OR (owner_user_id IS NOT NULL AND owner_user_id = actor_id
                AND (
                    subscription_owner_purchase_policy_valid(entitlement_policy_snapshot, herd_size)
                    OR (herd_size IS NULL AND billing_period_months IN (1, 12)
                        AND subscription_fixed_policy_valid(entitlement_policy_snapshot))
                )
                AND (operation = 'PURCHASE'
                    OR (operation IN ('RENEW','CHANGE') AND basis_subscription_id IS NULL AND basis_expires_at IS NOT NULL)))))
    OR (entitlement_policy_origin IN ('UNCONFIGURED','LEGACY_COMPAT')
        AND entitlement_policy_snapshot IS NULL AND entitlement_policy_revision IS NULL)
);

-- High 02 / T06: guard one unresolved checkout order per farm (for both v3 and v4 orders);
-- cross-farm per-owner concurrency is serialized by OwnerPurchaseOrderRepository.lockPurchases(owner) + hasUnresolved(owner, now).
DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE owner_user_id IS NOT NULL
      AND (herd_size IS NOT NULL OR billing_period_months IS NOT NULL)
      AND status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')
      AND settlement_applied_at IS NULL AND checkout_resolved_at IS NULL;

ALTER TABLE owner_plan_scheduled_changes
    ALTER COLUMN herd_size DROP NOT NULL,
    DROP CONSTRAINT owner_plan_scheduled_changes_herd_size_check,
    ADD COLUMN target_billing_period_months SMALLINT NOT NULL DEFAULT 12
        CHECK (target_billing_period_months IN (1, 12)),
    ADD CONSTRAINT ck_owner_scheduled_change_herd CHECK (herd_size IS NULL OR herd_size BETWEEN 1 AND 1000);

ALTER TABLE owner_term_upgrade_orders
    ALTER COLUMN annual_price_vnd DROP NOT NULL,
    ADD COLUMN full_period_price_vnd BIGINT
        CHECK (full_period_price_vnd IS NULL OR full_period_price_vnd BETWEEN 1 AND 999999999999),
    ADD COLUMN billing_period_months SMALLINT NOT NULL DEFAULT 12
        CHECK (billing_period_months IN (1, 12));

UPDATE owner_term_upgrade_orders
SET full_period_price_vnd = annual_price_vnd
WHERE full_period_price_vnd IS NULL;

ALTER TABLE owner_term_upgrade_orders
    ADD CONSTRAINT ck_owner_upgrade_price CHECK (annual_price_vnd IS NOT NULL OR full_period_price_vnd IS NOT NULL);

-- Expose billing_period_months on owner_current_plan so MRR divides each paid owner term by its real period (1 or 12).
CREATE OR REPLACE VIEW owner_current_plan AS
WITH owners AS (
    SELECT user_id AS owner_user_id FROM farm_memberships WHERE farm_role='FARM_OWNER' AND status='ACTIVE'
    UNION
    SELECT owner_user_id FROM owner_plan_terms
)
SELECT o.owner_user_id,
       coalesce(t.service_plan_id, d.plan_id) AS service_plan_id,
       coalesce(t.price_vnd, 0) AS price_vnd,
       t.expires_at,
       coalesce(t.billing_period_months, 12::smallint) AS billing_period_months
FROM owners o
LEFT JOIN LATERAL (
    SELECT t.service_plan_id,
           coalesce(t.full_period_price_vnd::numeric, t.price_vnd) AS price_vnd,
           LEAST(t.expires_at, t.converted_at) AS expires_at,
           t.billing_period_months
    FROM owner_plan_terms t
    WHERE t.owner_user_id=o.owner_user_id AND (
        tstzrange(t.effective_at, LEAST(t.expires_at, t.converted_at), '[)') @> now()
        OR (t.price_vnd>0 AND t.expires_at<=now() AND t.expires_at>now()-INTERVAL '168 hours'
            AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at)))
    ORDER BY t.effective_at DESC LIMIT 1
) t ON TRUE
LEFT JOIN owner_free_offer d ON t.service_plan_id IS NULL
WHERE coalesce(t.service_plan_id, d.plan_id) IS NOT NULL;
