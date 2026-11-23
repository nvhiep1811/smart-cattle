-- "Cập nhật thông số": a worker's own readings of one cow, handed in as their work and kept here until the owner
-- decides. Accepted, they are written into the cow's record (health log, growth record) as the worker's, at the time
-- they were taken; refused, they never are. A returned work sent again replaces them.
CREATE TABLE work_task_readings (
    work_task_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    temperature NUMERIC(4,1) CHECK (temperature BETWEEN 35 AND 42),
    weight_kg NUMERIC(7,2) CHECK (weight_kg > 0 AND weight_kg < 2000),
    signs JSONB NOT NULL DEFAULT '[]',
    other_signs JSONB NOT NULL DEFAULT '[]',
    note VARCHAR(500),
    measured_at TIMESTAMP NOT NULL,
    state VARCHAR(10) NOT NULL DEFAULT 'PENDING' CHECK (state IN ('PENDING','ACCEPTED','REJECTED')),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id)
);
CREATE INDEX idx_work_task_readings_cattle ON work_task_readings(farm_id, cattle_id);
