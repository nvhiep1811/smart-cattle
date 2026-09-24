CREATE TABLE batch_feed_revisions (
 farm_id UUID NOT NULL, production_batch_id UUID NOT NULL, revision BIGINT NOT NULL CHECK(revision>=0),
 PRIMARY KEY(farm_id,production_batch_id),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id)
);
CREATE TABLE feed_completeness_confirmations (
 id UUID PRIMARY KEY, farm_id UUID NOT NULL, production_batch_id UUID NOT NULL,
 period_from TIMESTAMP NOT NULL, period_to TIMESTAMP NOT NULL,
 source_revision BIGINT NOT NULL CHECK(source_revision>=0),
 confirmed_by UUID NOT NULL REFERENCES users(id), confirmed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 invalidated_at TIMESTAMPTZ,
 CHECK(period_to>period_from AND period_to-period_from<=interval '366 days'),
 FOREIGN KEY(farm_id,production_batch_id) REFERENCES production_batches(farm_id,id)
);
CREATE INDEX idx_feed_confirmation_period ON feed_completeness_confirmations(farm_id,production_batch_id,period_from,period_to);
