-- V262 was already exercised on development fixtures. Leave its checksum intact.
-- Stop before dropping legacy state; do not infer equivalent owner plans or settle payments here.
DO $$
DECLARE
    legacy_subscriptions_present BOOLEAN := to_regclass(format('%I.farm_subscriptions', current_schema())) IS NOT NULL;
    legacy_terms_present BOOLEAN := to_regclass(format('%I.farm_entitlement_terms', current_schema())) IS NOT NULL;
BEGIN
    -- An out-of-order run on a schema already retired by V262 cannot audit the missing legacy rows.
    IF NOT legacy_subscriptions_present AND NOT legacy_terms_present
       AND to_regclass(format('%I.owner_current_plan', current_schema())) IS NOT NULL THEN
        RETURN;
    END IF;

    IF NOT legacy_subscriptions_present OR NOT legacy_terms_present THEN
        RAISE EXCEPTION 'LEGACY_CUTOVER_SCHEMA_REQUIRES_REVIEW';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM farm_subscriptions s
        JOIN service_plans p ON p.id = s.service_plan_id
        WHERE s.status = 'ACTIVE' AND (s.expires_at IS NULL OR s.expires_at > CURRENT_TIMESTAMP)
          AND (s.contracted_price_vnd > 0 OR p.price > 0)
    ) OR EXISTS (
        SELECT 1
        FROM farm_entitlement_terms t
        JOIN service_plans p ON p.id = t.service_plan_id
        LEFT JOIN farm_subscriptions s ON s.id = t.subscription_id
        LEFT JOIN subscription_orders o ON o.id = t.source_order_id
        WHERE LEAST(t.expires_at, t.converted_at) > CURRENT_TIMESTAMP
          AND (p.price > 0 OR s.contracted_price_vnd > 0 OR o.payable_vnd > 0
               OR (o.settlement_applied_at IS NOT NULL AND NOT p.is_default))
    ) THEN
        RAISE EXCEPTION 'LEGACY_PAID_COVERAGE_REQUIRES_REVIEW';
    END IF;

    IF EXISTS (
        SELECT 1
        FROM subscription_orders o
        WHERE (o.owner_user_id IS NULL OR o.herd_size IS NULL)
          AND o.settlement_applied_at IS NULL AND o.checkout_resolved_at IS NULL
          AND (o.status IN ('CREATING', 'PENDING', 'RECONCILIATION_REQUIRED')
               OR (o.status = 'PREPARED' AND o.expires_at > CURRENT_TIMESTAMP))
    ) THEN
        RAISE EXCEPTION 'LEGACY_CHECKOUT_REQUIRES_REVIEW';
    END IF;
END;
$$;
