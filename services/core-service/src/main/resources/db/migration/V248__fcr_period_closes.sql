-- An FCR period closed by the owner: the numbers as they stood, kept for good. Closing never blocks later writes
-- (a hand-in kept with no signal must still land): what changed afterwards is shown against this snapshot.
-- Closing the same window again supersedes the earlier snapshot, which stays for the record.
CREATE TABLE fcr_period_closes (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    production_batch_id UUID NOT NULL,
    period_from TIMESTAMP NOT NULL,
    period_to TIMESTAMP NOT NULL,
    fcr NUMERIC(14, 6) NOT NULL CHECK (fcr > 0),
    total_feed_kg NUMERIC(16, 3) NOT NULL CHECK (total_feed_kg >= 0),
    total_gain_kg NUMERIC(16, 3) NOT NULL CHECK (total_gain_kg > 0),
    feed_cost NUMERIC(18, 2) NOT NULL CHECK (feed_cost >= 0),
    note VARCHAR(300),
    status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUPERSEDED')),
    closed_by UUID NOT NULL REFERENCES users(id),
    closed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    superseded_at TIMESTAMPTZ,
    CHECK (period_from < period_to),
    CHECK ((status = 'SUPERSEDED') = (superseded_at IS NOT NULL)),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_fcr_period_closes_active
    ON fcr_period_closes(farm_id, production_batch_id, period_from, period_to) WHERE status = 'ACTIVE';
CREATE INDEX idx_fcr_period_closes_batch ON fcr_period_closes(farm_id, production_batch_id, closed_at DESC);
