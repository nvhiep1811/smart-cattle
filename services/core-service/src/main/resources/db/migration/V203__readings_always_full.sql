-- Every "Cập nhật thông số" is a full check (V197) judged by the server (V170): temperature, weight and the condition,
-- Khoẻ only without a signal. Readings kept from before those rules are gone (dev data reseeded 2026-11-14), so the
-- room left for them is closed: no "not a full check", no "not assessed". The migration fails, rather than drop
-- anything, if such readings are still there.
ALTER TABLE work_task_readings DROP CONSTRAINT ck_readings_full_check;
ALTER TABLE work_task_readings DROP COLUMN full_check;
ALTER TABLE work_task_readings ALTER COLUMN temperature SET NOT NULL, ALTER COLUMN weight_kg SET NOT NULL,
    ALTER COLUMN healthy SET NOT NULL;
ALTER TABLE work_task_readings DROP CONSTRAINT ck_readings_condition;
ALTER TABLE work_task_readings ADD CONSTRAINT ck_readings_condition CHECK (
    (healthy AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb AND signals = '[]'::jsonb)
    OR (NOT healthy AND signals <> '[]'::jsonb));
