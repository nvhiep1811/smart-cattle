-- Keep the shared legacy validator for catalog, farm terms and existing orders.
CREATE FUNCTION subscription_owner_purchase_policy_valid(policy JSONB, herd INT)
RETURNS BOOLEAN LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    base_capabilities JSONB;
BEGIN
    IF jsonb_typeof(policy) IS DISTINCT FROM 'object'
        OR policy->'schemaVersion' IS DISTINCT FROM '3'::jsonb
        OR jsonb_typeof(policy->'capabilities') IS DISTINCT FROM 'array'
        OR jsonb_typeof(policy->'limits') IS DISTINCT FROM 'object' THEN
        RETURN FALSE;
    END IF;
    IF herd IS NULL OR herd NOT BETWEEN 1 AND 1000
        OR policy->'limits'->'activeCattle' IS DISTINCT FROM to_jsonb(herd)
        OR jsonb_typeof(policy->'limits'->'workerSeats') IS DISTINCT FROM 'number'
        OR COALESCE((policy->'limits'->'farms')::text, '') !~ '^[1-9][0-9]{0,9}$' THEN
        RETURN FALSE;
    END IF;
    IF (policy->'limits'->>'farms')::bigint > 2147483647 THEN
        RETURN FALSE;
    END IF;
    IF (SELECT count(*) FROM jsonb_array_elements(policy->'capabilities'))
        <> (SELECT count(DISTINCT value) FROM jsonb_array_elements(policy->'capabilities')) THEN
        RETURN FALSE;
    END IF;
    SELECT COALESCE(jsonb_agg(value), '[]'::jsonb) INTO base_capabilities
    FROM jsonb_array_elements(policy->'capabilities')
    WHERE value NOT IN ('"FCR_REPORT"'::jsonb, '"LOT_PROFIT"'::jsonb);
    RETURN subscription_entitlement_policy_valid(policy || jsonb_build_object(
        'schemaVersion', 2, 'capabilities', base_capabilities, 'limits', (policy->'limits') - 'farms'));
END;
$$;

ALTER TABLE subscription_orders DROP CONSTRAINT ck_order_entitlement_policy;
ALTER TABLE subscription_orders ADD CONSTRAINT ck_order_entitlement_policy CHECK (
    (entitlement_policy_origin = 'EXPLICIT' AND entitlement_policy_snapshot IS NOT NULL
        AND entitlement_policy_revision IS NOT NULL AND entitlement_policy_revision > 0
        AND (subscription_entitlement_policy_valid(entitlement_policy_snapshot)
            OR (operation = 'PURCHASE' AND owner_user_id IS NOT NULL AND owner_user_id = actor_id
                AND subscription_owner_purchase_policy_valid(entitlement_policy_snapshot, herd_size))))
    OR (entitlement_policy_origin IN ('UNCONFIGURED','LEGACY_COMPAT')
        AND entitlement_policy_snapshot IS NULL AND entitlement_policy_revision IS NULL)
);
