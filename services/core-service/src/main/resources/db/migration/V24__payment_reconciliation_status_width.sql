-- RECONCILIATION_REQUIRED exceeds the original local-only VARCHAR(20).
ALTER TABLE subscription_orders ALTER COLUMN status TYPE VARCHAR(32);
