-- A cow's skin photos at intake are one set of at most five: AI scans (screened by the model, metered on the farm's
-- vision allowance) and plain photos (kept as taken, not metered, no label). The work needs one AI scan per cow.
ALTER TABLE intake_line_scans
    ADD COLUMN kind VARCHAR(5) NOT NULL DEFAULT 'AI' CHECK (kind IN ('AI', 'PHOTO'));
ALTER TABLE intake_line_scans
    ALTER COLUMN predicted_label DROP NOT NULL,
    ALTER COLUMN confidence DROP NOT NULL,
    ALTER COLUMN model_version DROP NOT NULL,
    ALTER COLUMN needs_review DROP NOT NULL;
ALTER TABLE intake_line_scans ADD CONSTRAINT ck_intake_scan_kind CHECK (
    (kind = 'AI' AND predicted_label IS NOT NULL AND confidence IS NOT NULL AND model_version IS NOT NULL
        AND needs_review IS NOT NULL)
    OR (kind = 'PHOTO' AND predicted_label IS NULL AND confidence IS NULL AND model_version IS NULL
        AND needs_review IS NULL));

-- A cow the owner left to arrive with its own tag (V193 ON_COW): the people receiving it read its number off it, or give
-- it a free tag of the stock when it has none. Only such a line's tag is theirs to set; the owner's stock tags are fixed.
ALTER TABLE intake_order_lines ADD COLUMN tag_open BOOLEAN NOT NULL DEFAULT false;
UPDATE intake_order_lines SET tag_open = true WHERE tag_source = 'ON_COW';
