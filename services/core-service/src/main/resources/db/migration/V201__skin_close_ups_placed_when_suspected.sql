-- A close-up of a cow's skin set (V200) is placed on the cow only when the AI suspects it of LSD, at any confidence:
-- pinned on a side photo once the AI has read it, before the set is handed in. One the AI reads healthy is a sign of
-- health and is never placed. Pins kept on healthy close-ups before this rule go.

ALTER TABLE intake_line_scans DROP CONSTRAINT ck_intake_scan_frame;
UPDATE intake_line_scans SET side = NULL, pin_x = NULL, pin_y = NULL
    WHERE framed AND kind = 'AI' AND predicted_label = 'HEALTHY';
ALTER TABLE intake_line_scans ADD CONSTRAINT ck_intake_scan_frame CHECK (
    (NOT framed AND angle IS NULL AND side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
    OR (framed AND kind = 'PHOTO' AND angle IS NOT NULL AND side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
    OR (framed AND kind = 'AI' AND angle IS NULL AND predicted_label = 'HEALTHY'
        AND side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
    OR (framed AND kind = 'AI' AND angle IS NULL AND predicted_label = 'LSD' AND (
        (side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
        OR (side IS NOT NULL AND pin_x IS NOT NULL AND pin_y IS NOT NULL
            AND pin_x BETWEEN 0 AND 1 AND pin_y BETWEEN 0 AND 1))));

-- Readings keep a row only for a close-up placed, so only for one the AI suspects (the service holds that the label is
-- LSD; it lives on the diagnosis record).
DELETE FROM reading_close_ups c USING diagnosis_records d
    WHERE d.farm_id = c.farm_id AND d.id = c.diagnosis_id AND d.predicted_label <> 'LSD';
