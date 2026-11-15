-- Append-only replacement chain: one successor even if that successor is later voided.
-- Existing active-occurrence uniqueness remains the independent duplicate-actual guard.
ALTER TABLE daily_feed_logs
    ADD COLUMN predecessor_id UUID,
    ADD COLUMN replacement_reason VARCHAR(1000),
    ADD CONSTRAINT fk_feed_replacement_predecessor FOREIGN KEY(farm_id,predecessor_id)
        REFERENCES daily_feed_logs(farm_id,id),
    ADD CONSTRAINT uq_feed_replacement_predecessor UNIQUE(farm_id,predecessor_id),
    ADD CONSTRAINT ck_feed_replacement CHECK (
        (predecessor_id IS NULL AND replacement_reason IS NULL)
        OR (predecessor_id IS NOT NULL AND predecessor_id<>id
            AND replacement_reason IS NOT NULL AND length(btrim(replacement_reason))>0
            AND schedule_id IS NOT NULL AND occurrence_at IS NOT NULL AND fed_at>=occurrence_at)
    );
