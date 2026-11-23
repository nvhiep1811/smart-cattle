-- PostgreSQL accepts UNKNOWN in CHECK expressions. Require non-null bindings
-- explicitly rather than trusting equality with a nullable source reference.
ALTER TABLE subscription_entitlement_legacy_inventory
    ADD CONSTRAINT ck_legacy_inventory_bound_source CHECK (
        (source_kind='SUBSCRIPTION' AND subscription_id IS NOT NULL
            AND subscription_id=source_id AND source_order_id IS NULL)
        OR (source_kind='CHANGE' AND subscription_id IS NULL
            AND source_order_id IS NOT NULL AND expires_at IS NOT NULL)
        OR (source_kind='DISPATCH' AND subscription_id IS NULL
            AND source_order_id IS NOT NULL AND source_order_id=source_id AND expires_at IS NULL)
    );
