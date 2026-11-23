-- Khoẻ never goes with a sign of illness: the signals the server saw (fever or warm, a skin the AI suspects, weight
-- lost, a sign ticked or typed; work_task_readings.signals) make the cow not healthy, even with no sign ticked.
-- Not assessed (healthy NULL) stays only for readings kept before the full check (V197).
ALTER TABLE work_task_readings DROP CONSTRAINT ck_readings_condition;
ALTER TABLE work_task_readings ADD CONSTRAINT ck_readings_condition CHECK (
    (healthy IS TRUE AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb AND signals = '[]'::jsonb)
    OR (healthy IS NULL AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb)
    OR (healthy IS FALSE AND (signs <> '[]'::jsonb OR other_signs <> '[]'::jsonb OR signals <> '[]'::jsonb)));
