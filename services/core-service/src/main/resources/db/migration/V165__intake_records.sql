-- What the people doing an intake record for each cow before the owner accepts it: the signs the farm's list lacks
-- (typed by them, kept on that cow until the owner adds them to the list) and the AI skin scans of each cow, whose
-- images live with the diagnosis images. The cows themselves join the herd only when the owner accepts the intake.
ALTER TABLE intake_order_lines ADD COLUMN other_signs JSONB NOT NULL DEFAULT '[]'::jsonb;
-- About how old the cows are when bought (a herd animal has a birth date or an estimated age).
ALTER TABLE intake_orders ADD COLUMN age_months INTEGER CHECK (age_months IS NULL OR age_months BETWEEN 0 AND 240);

CREATE TABLE intake_line_scans (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    line_id UUID NOT NULL REFERENCES intake_order_lines(id) ON DELETE CASCADE,
    object_key VARCHAR(300) NOT NULL,
    media_type VARCHAR(20) NOT NULL CHECK (media_type IN ('image/jpeg', 'image/png')),
    predicted_label VARCHAR(10) NOT NULL CHECK (predicted_label IN ('LSD', 'HEALTHY')),
    confidence NUMERIC(5, 2) NOT NULL CHECK (confidence >= 0 AND confidence <= 100),
    model_version VARCHAR(100) NOT NULL,
    needs_review BOOLEAN NOT NULL,
    -- The model's quality reasons and the screening reasons, in their contract order; the comment is built from them.
    reasons JSONB NOT NULL DEFAULT '[]'::jsonb,
    taken_at TIMESTAMP NOT NULL,
    taken_by UUID
);
CREATE INDEX idx_intake_scans_line ON intake_line_scans(farm_id, line_id, taken_at);
