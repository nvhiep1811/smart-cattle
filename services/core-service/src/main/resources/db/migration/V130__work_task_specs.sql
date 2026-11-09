-- What a work task is (one of the shared task types), the evidence it needs to be accepted and how the owner
-- reviews it, plus what the worker has turned in. A task handed out from a lot's care plan also records the plan
-- item it came from (lot, date, slot = "HH:MM|title"), so one plan item becomes at most one live task.
CREATE TABLE work_task_specs (
    work_task_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    task_type VARCHAR(20) NOT NULL,
    review_level VARCHAR(10) NOT NULL CHECK (review_level IN ('auto', 'light', 'verify', 'strict')),
    evidence JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(evidence) = 'array'),
    submitted JSONB NOT NULL DEFAULT '[]'::jsonb CHECK (jsonb_typeof(submitted) = 'array'),
    submitted_by UUID REFERENCES users(id) ON DELETE SET NULL,
    submitted_at TIMESTAMPTZ,
    production_batch_id UUID REFERENCES production_batches(id) ON DELETE SET NULL,
    plan_date DATE,
    plan_slot VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id) ON DELETE CASCADE
);

CREATE UNIQUE INDEX uq_work_task_specs_plan_item ON work_task_specs (farm_id, production_batch_id, plan_date, plan_slot)
    WHERE production_batch_id IS NOT NULL;
CREATE INDEX idx_work_task_specs_plan_day ON work_task_specs (farm_id, plan_date) WHERE plan_date IS NOT NULL;
