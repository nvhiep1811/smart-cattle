-- Keep immutable payment evidence while retiring the per-farm scheduling and access model.
CREATE TABLE retired_subscription_lifecycle_audit (
    id UUID NOT NULL,
    source VARCHAR(40) NOT NULL,
    actor_id UUID,
    action VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (id, source)
);
INSERT INTO retired_subscription_lifecycle_audit(id,source,actor_id,action,created_at)
SELECT id,'SUBSCRIPTION_CHANGE',NULL::uuid,'CHANGE_SCHEDULED',created_at FROM farm_subscription_changes
UNION ALL
SELECT id,'SUBSCRIPTION_CHANGE_APPLIED',NULL::uuid,'CHANGE_APPLIED',applied_at
FROM farm_subscription_changes WHERE status='APPLIED' AND applied_at IS NOT NULL
UNION ALL
SELECT id,'SUBSCRIPTION_CANCELLATION',requested_by,'CANCELLATION_REQUESTED',requested_at
FROM farm_subscription_cancellations
UNION ALL
SELECT id,'SUBSCRIPTION_CANCELLATION_RESOLVED',NULL::uuid,
       CASE WHEN status='APPLIED' THEN 'CANCELLATION_APPLIED' ELSE 'CANCELLATION_SUPERSEDED' END,resolved_at
FROM farm_subscription_cancellations WHERE status IN ('APPLIED','SUPERSEDED') AND resolved_at IS NOT NULL;

ALTER TABLE subscription_orders DROP CONSTRAINT subscription_orders_basis_subscription_id_fkey;
DROP INDEX uq_subscription_order_unresolved;
CREATE UNIQUE INDEX uq_subscription_order_unresolved ON subscription_orders(farm_id)
    WHERE owner_user_id IS NOT NULL AND herd_size IS NOT NULL
      AND status IN ('PREPARED','CREATING','RECONCILIATION_REQUIRED')
      AND settlement_applied_at IS NULL AND checkout_resolved_at IS NULL;

ALTER TABLE subscription_credit_journal
    DROP CONSTRAINT subscription_credit_journal_source_term_id_farm_id_fkey,
    DROP CONSTRAINT subscription_credit_journal_reservation_id_farm_id_fkey;
ALTER TABLE subscription_upgrade_quotes DROP CONSTRAINT subscription_upgrade_quotes_id_farm_id_fkey;
ALTER TABLE subscription_credit_journal RENAME TO retired_subscription_credit_journal;
ALTER TABLE subscription_credit_accounts RENAME TO retired_subscription_credit_accounts;
ALTER TABLE subscription_upgrade_quotes RENAME TO retired_subscription_upgrade_quotes;

DROP TABLE farm_subscription_changes, farm_subscription_cancellations, farm_subscriptions,
    farm_entitlement_terms, subscription_entitlement_legacy_inventory, subscription_entitlement_rollout,
    subscription_monetary_segments, subscription_upgrade_applications, subscription_upgrade_checkout_closures,
    subscription_upgrade_time_evidence, subscription_upgrade_time_observations, subscription_credit_reservations;

-- Historical farm receipts stay replayable. Every newly created farm is active.
ALTER TABLE farm_creation_receipts
    DROP CONSTRAINT farm_creation_result_state_check,
    DROP CONSTRAINT farm_creation_receipts_initial_access_state_check,
    ALTER COLUMN initial_access_state SET DEFAULT 'ACTIVE',
    ADD CONSTRAINT farm_creation_result_state_check CHECK (
        (initial_farm_status='ACTIVE' AND initial_access_state IN ('FREE','ACTIVE'))
        OR (initial_farm_status='PENDING_ACTIVATION' AND initial_access_state='PENDING_PAYMENT'));

UPDATE farms SET status='SUSPENDED',version=version+1 WHERE status='PENDING_ACTIVATION';
ALTER TABLE farms DROP CONSTRAINT farms_status_check;
ALTER TABLE farms ADD CONSTRAINT farms_status_check CHECK (status IN ('ACTIVE','SUSPENDED','CLOSED'));

DROP TABLE farm_free_legacy_inventory, onboarding_policy_cutovers;
DROP FUNCTION protect_onboarding_policy_cutover();
ALTER TABLE owner_free_allocations ALTER COLUMN farm_id DROP NOT NULL;

CREATE OR REPLACE FUNCTION protect_farm_free_proof() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Free eligibility proofs are immutable' USING ERRCODE='23514';
    END IF;
    IF NEW.farm_id IS NOT NULL AND NOT EXISTS (SELECT 1 FROM farm_memberships
            WHERE farm_id=NEW.farm_id AND user_id=NEW.owner_user_id AND farm_role='FARM_OWNER') THEN
        RAISE EXCEPTION 'Free eligibility requires the farm owner' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END;
$$;

-- Keep plan IDs referenced by offers and audit rows. Retire the old visible catalog.
UPDATE service_plans p SET code='OWNER_BASIC',name='Cơ bản',version=version+1
WHERE p.code='DEFAULT' AND p.is_default AND p.formula IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM service_plans other WHERE other.code='OWNER_BASIC');

UPDATE service_plans SET status='DISABLED',version=version+1
WHERE status='ACTIVE' AND (formula IS NULL OR formula_revision=0);

CREATE OR REPLACE FUNCTION backfill_owner_free_terms() RETURNS INT LANGUAGE SQL AS $$
WITH eligible AS (
    SELECT DISTINCT ON (m.user_id) m.user_id AS owner_id, m.farm_id
    FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
    WHERE m.farm_role='FARM_OWNER' AND m.status='ACTIVE' AND f.status='ACTIVE'
      AND u.enabled AND u.platform_role IS NULL
      AND NOT EXISTS (SELECT 1 FROM farm_memberships other WHERE other.farm_id=m.farm_id
          AND other.farm_role='FARM_OWNER' AND other.status='ACTIVE' AND other.user_id<>m.user_id)
      AND NOT EXISTS (SELECT 1 FROM owner_plan_terms t WHERE t.owner_user_id=m.user_id)
    ORDER BY m.user_id,f.created_at,f.id
), granted AS (
    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,policy_snapshot,policy_revision)
    SELECT gen_random_uuid(),e.owner_id,o.plan_id,o.cows,0,CURRENT_TIMESTAMP,o.policy,o.revision
    FROM eligible e CROSS JOIN owner_free_offer o
    ON CONFLICT DO NOTHING RETURNING owner_user_id
), proofs AS (
    INSERT INTO owner_free_allocations(owner_user_id,farm_id,source)
    SELECT e.owner_id,e.farm_id,'BACKFILL' FROM eligible e JOIN granted g ON g.owner_user_id=e.owner_id
    ON CONFLICT DO NOTHING
)
SELECT count(*)::int FROM granted;
$$;
SELECT backfill_owner_free_terms();

-- Platform read models use the same live or grace coverage as account entitlements.
CREATE VIEW owner_current_plan AS
WITH owners AS (
    SELECT user_id AS owner_user_id FROM farm_memberships WHERE farm_role='FARM_OWNER' AND status='ACTIVE'
    UNION
    SELECT owner_user_id FROM owner_plan_terms
)
SELECT o.owner_user_id,coalesce(t.service_plan_id,d.plan_id) AS service_plan_id,
       coalesce(t.price_vnd,0) AS price_vnd,t.expires_at
FROM owners o
LEFT JOIN LATERAL (
    SELECT t.service_plan_id,t.price_vnd,LEAST(t.expires_at,t.converted_at) AS expires_at
    FROM owner_plan_terms t
    WHERE t.owner_user_id=o.owner_user_id AND (
        tstzrange(t.effective_at,LEAST(t.expires_at,t.converted_at),'[)') @> now()
        OR (t.price_vnd>0 AND t.expires_at<=now() AND t.expires_at>now()-INTERVAL '168 hours'
            AND (t.converted_at IS NULL OR t.converted_at>=t.expires_at)))
    ORDER BY t.effective_at DESC LIMIT 1
) t ON TRUE
LEFT JOIN owner_free_offer d ON t.service_plan_id IS NULL
WHERE coalesce(t.service_plan_id,d.plan_id) IS NOT NULL;

CREATE VIEW farm_current_owner_plan AS
SELECT m.farm_id,p.owner_user_id,p.service_plan_id,p.price_vnd,p.expires_at
FROM farm_memberships m JOIN owner_current_plan p ON p.owner_user_id=m.user_id
WHERE m.farm_role='FARM_OWNER' AND m.status='ACTIVE';
