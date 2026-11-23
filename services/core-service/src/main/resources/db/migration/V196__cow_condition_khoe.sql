-- A cow's condition, as the worker gives it, is one of three and never two at once: not assessed (healthy NULL, no
-- signs), Khoẻ (healthy TRUE, no signs) or showing signs (healthy FALSE, at least one sign, the farm's or typed).
-- The intake already records it so (V164); "Cập nhật thông số" now records Khoẻ too, instead of reading it into a
-- temperature with nothing seen.
ALTER TABLE intake_order_lines ADD CONSTRAINT ck_intake_line_condition CHECK (
    (healthy IS NOT FALSE AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb)
    OR (healthy IS FALSE AND (signs <> '[]'::jsonb OR other_signs <> '[]'::jsonb)));

ALTER TABLE work_task_readings ADD COLUMN healthy BOOLEAN;
UPDATE work_task_readings SET healthy = false WHERE signs <> '[]'::jsonb OR other_signs <> '[]'::jsonb;
ALTER TABLE work_task_readings ADD CONSTRAINT ck_readings_condition CHECK (
    (healthy IS NOT FALSE AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb)
    OR (healthy IS FALSE AND (signs <> '[]'::jsonb OR other_signs <> '[]'::jsonb)));
