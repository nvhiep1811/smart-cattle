-- What the server checked when work was handed in (bag count, ration, photos, pace, random check), each PASS, WARN
-- or FAIL; one FAIL makes the work suspect: it never passes on its own and the owners are told at once.
ALTER TABLE work_task_specs ADD COLUMN checks JSONB;
ALTER TABLE work_task_specs ADD COLUMN suspect BOOLEAN NOT NULL DEFAULT false;
CREATE INDEX idx_work_task_specs_suspect ON work_task_specs(farm_id) WHERE suspect;

-- Opened bags of a feed left in a barn's feed bin between meals; the next meal uses them first. Settled when a
-- feeding is accepted: what was there + bags taken from the store - bags poured.
CREATE TABLE barn_feed_bags (
    farm_id UUID NOT NULL,
    barn_id UUID NOT NULL,
    feed_type_id UUID NOT NULL,
    open_bags NUMERIC(6,1) NOT NULL DEFAULT 0 CHECK (open_bags >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (farm_id, barn_id, feed_type_id),
    FOREIGN KEY (farm_id, barn_id) REFERENCES barns(farm_id, id),
    FOREIGN KEY (farm_id, feed_type_id) REFERENCES feed_types(farm_id, id)
);
