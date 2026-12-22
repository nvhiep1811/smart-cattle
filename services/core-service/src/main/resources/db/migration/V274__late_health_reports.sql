-- An observation received after a sale is evidence, never a clinical or sale mutation.
CREATE TABLE late_health_reports (
    id uuid PRIMARY KEY,
    farm_id uuid NOT NULL,
    cattle_id uuid NOT NULL,
    sale_id uuid NOT NULL,
    reporter_id uuid NOT NULL REFERENCES users(id),
    received_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    report jsonb NOT NULL CHECK (jsonb_typeof(report) = 'object'),
    reviewed_at timestamptz,
    reviewer_id uuid REFERENCES users(id),
    review_note varchar(1000),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    FOREIGN KEY (farm_id, sale_id) REFERENCES sale_transactions(farm_id, id),
    CHECK ((reviewed_at IS NULL AND reviewer_id IS NULL AND review_note IS NULL)
        OR (reviewed_at IS NOT NULL AND reviewer_id IS NOT NULL AND review_note IS NOT NULL AND btrim(review_note) <> ''))
);
CREATE INDEX late_health_reports_queue ON late_health_reports
    (farm_id, (reviewed_at IS NOT NULL), received_at DESC, id DESC);
