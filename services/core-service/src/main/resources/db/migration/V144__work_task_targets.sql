-- Work done animal by animal (đo nhiệt, cân, khám, quét da): the cows a task covers, in the order the worker goes
-- through them, and what was recorded for each (values by evidence index) or why it was skipped.
CREATE TABLE work_task_targets (
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    position INT NOT NULL CHECK (position >= 0),
    results JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(results) = 'array'),
    skipped VARCHAR(20) CHECK (skipped IN ('NOT_FOUND', 'SICK', 'OTHER')),
    done_by UUID REFERENCES users(id) ON DELETE SET NULL,
    done_at TIMESTAMP,
    PRIMARY KEY (work_task_id, cattle_id),
    UNIQUE (work_task_id, position),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id) ON DELETE CASCADE,
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id) ON DELETE CASCADE,
    CHECK (done_at IS NOT NULL OR (results = '[]'::jsonb AND skipped IS NULL))
);
CREATE INDEX idx_work_task_targets_cattle ON work_task_targets (farm_id, cattle_id);
