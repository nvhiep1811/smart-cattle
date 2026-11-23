-- An intake's cow takes the same rule as "Cập nhật thông số" (V198): the signs of illness the server sees in it (fever
-- or warm, an AI scan suspecting LSD, a sign ticked or typed) are kept with it, make it not healthy even with no sign
-- ticked, and never go with Khoẻ. Not recorded (healthy NULL) holds no sign; the server works the signals out again
-- whenever the cow's temperature, signs or AI scans change.
ALTER TABLE intake_order_lines ADD COLUMN signals JSONB NOT NULL DEFAULT '[]'::jsonb;
ALTER TABLE intake_order_lines DROP CONSTRAINT ck_intake_line_condition;
ALTER TABLE intake_order_lines ADD CONSTRAINT ck_intake_line_condition CHECK (
    (healthy IS TRUE AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb AND signals = '[]'::jsonb)
    OR (healthy IS NULL AND signs = '[]'::jsonb AND other_signs = '[]'::jsonb)
    OR (healthy IS FALSE AND (signs <> '[]'::jsonb OR other_signs <> '[]'::jsonb OR signals <> '[]'::jsonb)));
