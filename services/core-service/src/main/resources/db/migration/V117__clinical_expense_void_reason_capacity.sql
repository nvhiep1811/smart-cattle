-- Clinical void commands accept up to 2,000 characters and preserve the full reason in source expenses.
-- Widen only: existing values, expense constraints and manual/feed request limits remain unchanged.
ALTER TABLE expense_records ALTER COLUMN void_reason TYPE VARCHAR(2000);
