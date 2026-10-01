-- Check existing documents under the unchanged v1 validator before widening it.
-- Never manufacture quotas or rewrite a catalog/order/purchased policy.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM service_plans WHERE entitlement_policy IS NOT NULL
            AND NOT subscription_entitlement_policy_valid(entitlement_policy))
        OR EXISTS (SELECT 1 FROM subscription_orders WHERE entitlement_policy_snapshot IS NOT NULL
            AND NOT subscription_entitlement_policy_valid(entitlement_policy_snapshot))
        OR EXISTS (SELECT 1 FROM farm_entitlement_terms WHERE policy_snapshot IS NOT NULL
            AND NOT subscription_entitlement_policy_valid(policy_snapshot)) THEN
        RAISE EXCEPTION 'Existing entitlement policy requires review';
    END IF;
END;
$$;

CREATE OR REPLACE FUNCTION subscription_entitlement_policy_valid(policy JSONB)
RETURNS BOOLEAN LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    capability JSONB;
    quota JSONB;
    entry RECORD;
    version TEXT;
BEGIN
    IF policy IS NULL OR jsonb_typeof(policy) IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF NOT (policy ?& ARRAY['schemaVersion','capabilities','limits'])
        OR (SELECT count(*) FROM jsonb_object_keys(policy)) <> 3
        OR jsonb_typeof(policy->'schemaVersion') IS DISTINCT FROM 'number'
        OR (policy->'schemaVersion')::TEXT NOT IN ('1','2')
        OR jsonb_typeof(policy->'capabilities') IS DISTINCT FROM 'array'
        OR jsonb_typeof(policy->'limits') IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    version := (policy->'schemaVersion')::TEXT;
    IF version = '1' THEN
        IF NOT ((policy->'limits') ?& ARRAY['activeCattle','workerSeats'])
            OR (SELECT count(*) FROM jsonb_object_keys(policy->'limits')) <> 2 THEN
            RETURN FALSE;
        END IF;
    ELSE
        IF NOT ((policy->'limits') ?& ARRAY['activeCattle','workerSeats','aiAgentMonthly','aiVisionMonthly'])
            OR (SELECT count(*) FROM jsonb_object_keys(policy->'limits')) <> 4 THEN
            RETURN FALSE;
        END IF;
    END IF;
    FOR capability IN SELECT value FROM jsonb_array_elements(policy->'capabilities') LOOP
        IF jsonb_typeof(capability) IS DISTINCT FROM 'string'
            OR capability NOT IN ('"AI_AGENT"'::JSONB, '"AI_VISION"'::JSONB) THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    IF (SELECT count(*) FROM jsonb_array_elements(policy->'capabilities'))
        <> (SELECT count(DISTINCT value) FROM jsonb_array_elements(policy->'capabilities')) THEN
        RETURN FALSE;
    END IF;
    FOR entry IN SELECT key,value FROM jsonb_each(policy->'limits') LOOP
        quota := entry.value;
        IF jsonb_typeof(quota) = 'null' THEN
            IF entry.key IN ('aiAgentMonthly','aiVisionMonthly') THEN
                RETURN FALSE;
            END IF;
            CONTINUE;
        END IF;
        IF jsonb_typeof(quota) IS DISTINCT FROM 'number' OR quota::TEXT !~ '^(0|[1-9][0-9]*)$' THEN
            RETURN FALSE;
        END IF;
        IF quota::TEXT::NUMERIC > 9223372036854775807 THEN
            RETURN FALSE;
        END IF;
    END LOOP;
    IF version = '2' THEN
        IF (NOT ((policy->'capabilities') @> '["AI_AGENT"]'::JSONB)
                AND (policy->'limits'->>'aiAgentMonthly')::NUMERIC <> 0)
            OR (NOT ((policy->'capabilities') @> '["AI_VISION"]'::JSONB)
                AND (policy->'limits'->>'aiVisionMonthly')::NUMERIC <> 0) THEN
            RETURN FALSE;
        END IF;
    END IF;
    RETURN TRUE;
END;
$$;
