-- Freeze evidence once, before new application writers can mutate purchased coverage.
-- No numeric policy is inferred from price, plan name or marketing metadata.
CREATE TABLE subscription_entitlement_legacy_inventory (
    source_id UUID PRIMARY KEY,
    source_kind VARCHAR(20) NOT NULL CHECK (source_kind IN ('SUBSCRIPTION','CHANGE','DISPATCH')),
    farm_id UUID NOT NULL REFERENCES farms(id),
    service_plan_id UUID NOT NULL REFERENCES service_plans(id),
    subscription_id UUID,
    source_order_id UUID,
    effective_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ,
    captured_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reviewed_at TIMESTAMPTZ,
    FOREIGN KEY (farm_id,subscription_id,service_plan_id)
        REFERENCES farm_subscriptions(farm_id,id,service_plan_id),
    FOREIGN KEY (farm_id,source_order_id,service_plan_id)
        REFERENCES subscription_orders(farm_id,id,plan_id),
    CHECK (expires_at IS NULL OR expires_at > effective_at),
    CHECK ((source_kind='SUBSCRIPTION' AND subscription_id=source_id AND source_order_id IS NULL)
        OR (source_kind='CHANGE' AND subscription_id IS NULL AND source_order_id IS NOT NULL AND expires_at IS NOT NULL)
        OR (source_kind='DISPATCH' AND subscription_id IS NULL AND source_order_id=source_id AND expires_at IS NULL))
);
CREATE INDEX idx_legacy_entitlement_farm ON subscription_entitlement_legacy_inventory(farm_id,source_kind);

INSERT INTO subscription_entitlement_legacy_inventory
    (source_id,source_kind,farm_id,service_plan_id,subscription_id,effective_at,expires_at)
SELECT s.id,'SUBSCRIPTION',s.farm_id,s.service_plan_id,s.id,s.started_at,s.expires_at
FROM farm_subscriptions s JOIN service_plans p ON p.id=s.service_plan_id
CROSS JOIN subscription_entitlement_rollout r
WHERE NOT p.is_default AND s.started_at<=r.migration_cutoff
    AND (s.expires_at IS NULL OR s.expires_at>r.migration_cutoff);

-- An already-applied same-plan change can be folded into its subscription row.
-- Capture it only when no such purchased range already represents it.
INSERT INTO subscription_entitlement_legacy_inventory
    (source_id,source_kind,farm_id,service_plan_id,source_order_id,effective_at,expires_at)
SELECT c.id,'CHANGE',c.farm_id,c.service_plan_id,c.source_order_id,c.effective_at,c.expires_at
FROM farm_subscription_changes c CROSS JOIN subscription_entitlement_rollout r
WHERE c.created_at<=r.migration_cutoff AND c.expires_at>r.migration_cutoff
    AND c.status IN ('SCHEDULED','RETRYABLE','APPLIED')
    AND NOT (c.status='APPLIED' AND EXISTS (
        SELECT 1 FROM farm_subscriptions s WHERE s.farm_id=c.farm_id
            AND s.service_plan_id=c.service_plan_id AND s.started_at<=c.effective_at AND s.expires_at>=c.expires_at));

INSERT INTO subscription_entitlement_legacy_inventory
    (source_id,source_kind,farm_id,service_plan_id,source_order_id,effective_at)
SELECT o.id,'DISPATCH',o.farm_id,o.plan_id,o.id,o.dispatched_at
FROM subscription_orders o CROSS JOIN subscription_entitlement_rollout r
WHERE o.entitlement_policy_origin='UNCONFIGURED' AND o.dispatched_at<=r.migration_cutoff;

UPDATE subscription_orders o SET entitlement_policy_origin='LEGACY_COMPAT'
WHERE EXISTS (SELECT 1 FROM subscription_entitlement_legacy_inventory i
    WHERE i.source_kind='DISPATCH' AND i.source_order_id=o.id);

-- A preparation is not a purchase. Never send an old ambiguous offer to the provider.
UPDATE subscription_orders o SET status='EXPIRED'
FROM subscription_entitlement_rollout r
WHERE o.status='PREPARED' AND o.dispatched_at IS NULL
    AND o.created_at<=r.migration_cutoff AND o.entitlement_policy_origin='UNCONFIGURED';
