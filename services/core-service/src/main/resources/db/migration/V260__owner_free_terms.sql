-- Install the approved Basic formula for the original catalog when no formula has been configured.
UPDATE service_plans SET formula_revision=1, formula='{
    "baseFeeVnd":0,"perCowVnd":10000,"freeCows":50,"staffBase":2,"staffPerStep":1,"farms":1,
    "scanOn":true,"scanBase":0,"scanPerCow":1,"botOn":true,"botBase":0,"botPerCow":0.4,
    "fcrReport":false,"lotProfit":false,"stepCows":50
}'::jsonb
WHERE code='DEFAULT' AND is_default AND status='ACTIVE' AND currency='VND' AND price=0 AND formula IS NULL;

CREATE VIEW owner_free_offer AS
SELECT p.id AS plan_id, p.formula_revision AS revision, n.cows,
       jsonb_build_object('schemaVersion',3,
           'capabilities',to_jsonb(array_remove(ARRAY[
               CASE WHEN (p.formula->>'scanOn')::boolean THEN 'AI_VISION' END,
               CASE WHEN (p.formula->>'botOn')::boolean THEN 'AI_AGENT' END,
               CASE WHEN (p.formula->>'fcrReport')::boolean THEN 'FCR_REPORT' END,
               CASE WHEN (p.formula->>'lotProfit')::boolean THEN 'LOT_PROFIT' END
           ],NULL)),
           'limits',jsonb_build_object(
               'activeCattle',n.cows,
               'workerSeats',(p.formula->>'staffBase')::bigint+(p.formula->>'staffPerStep')::bigint*(n.cows/50),
               'farms',(p.formula->>'farms')::int,
               'aiVisionMonthly',CASE WHEN (p.formula->>'scanOn')::boolean THEN
                   round((p.formula->>'scanBase')::numeric+(p.formula->>'scanPerCow')::numeric*n.cows)::bigint ELSE 0 END,
               'aiAgentMonthly',CASE WHEN (p.formula->>'botOn')::boolean THEN
                   round((p.formula->>'botBase')::numeric+(p.formula->>'botPerCow')::numeric*n.cows)::bigint ELSE 0 END
           )) AS policy
FROM service_plans p CROSS JOIN LATERAL (SELECT (p.formula->>'freeCows')::int AS cows) n
WHERE p.is_default AND p.status='ACTIVE' AND p.currency='VND' AND p.price=0
  AND p.formula_revision>0 AND p.formula IS NOT NULL AND n.cows>0
  AND (p.formula->>'baseFeeVnd')::bigint=0 AND (p.formula->>'stepCows')::int>0;

ALTER TABLE owner_free_allocations DROP CONSTRAINT owner_free_allocations_source_check;
ALTER TABLE owner_free_allocations ADD CONSTRAINT owner_free_allocations_source_check
    CHECK (source IN ('NEW_OWNER','BACKFILL'));

CREATE FUNCTION backfill_owner_free_terms() RETURNS INT LANGUAGE SQL AS $$
WITH eligible AS (
    SELECT DISTINCT ON (m.user_id) m.user_id AS owner_id, m.farm_id
    FROM farm_memberships m JOIN farms f ON f.id=m.farm_id JOIN users u ON u.id=m.user_id
    WHERE m.farm_role='FARM_OWNER' AND m.status='ACTIVE' AND f.status='ACTIVE'
      AND u.enabled AND u.platform_role IS NULL
      AND NOT EXISTS (SELECT 1 FROM farm_memberships other WHERE other.farm_id=m.farm_id
          AND other.farm_role='FARM_OWNER' AND other.status='ACTIVE' AND other.user_id<>m.user_id)
      AND NOT EXISTS (SELECT 1 FROM owner_plan_terms t WHERE t.owner_user_id=m.user_id)
      AND NOT EXISTS (SELECT 1 FROM farm_memberships owned
          JOIN farm_subscriptions s ON s.farm_id=owned.farm_id
          JOIN service_plans p ON p.id=s.service_plan_id
          WHERE owned.user_id=m.user_id AND owned.farm_role='FARM_OWNER' AND NOT p.is_default)
      AND NOT EXISTS (SELECT 1 FROM farm_memberships owned
          JOIN farm_subscription_changes c ON c.farm_id=owned.farm_id
          JOIN service_plans p ON p.id=c.service_plan_id
          WHERE owned.user_id=m.user_id AND owned.farm_role='FARM_OWNER' AND NOT p.is_default
            AND c.status IN ('SCHEDULED','RETRYABLE','APPLIED'))
    ORDER BY m.user_id,f.created_at,f.id
), granted AS (
    INSERT INTO owner_plan_terms(id,owner_user_id,service_plan_id,herd_size,price_vnd,effective_at,policy_snapshot,policy_revision)
    SELECT gen_random_uuid(),e.owner_id,o.plan_id,o.cows,0,CURRENT_TIMESTAMP,o.policy,o.revision
    FROM eligible e CROSS JOIN owner_free_offer o
    ON CONFLICT DO NOTHING RETURNING owner_user_id
), proofs AS (
    INSERT INTO owner_free_allocations(owner_user_id,farm_id,source)
    SELECT e.owner_id,e.farm_id,'BACKFILL'
    FROM eligible e JOIN granted g ON g.owner_user_id=e.owner_id
    CROSS JOIN onboarding_policy_cutovers p
    WHERE p.singleton AND p.phase='ACTIVE'
      AND NOT EXISTS (SELECT 1 FROM farm_free_legacy_inventory l WHERE l.owner_user_id=e.owner_id)
    ON CONFLICT DO NOTHING
)
SELECT count(*)::int FROM granted;
$$;

SELECT backfill_owner_free_terms();
