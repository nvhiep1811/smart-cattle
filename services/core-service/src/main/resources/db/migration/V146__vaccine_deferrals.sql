-- Tiêm bù: a lot's vaccine dose a sick cow did not get. It is held while the cow's case is open, falls due once the
-- case closes well (at once when not sick, a week after recovering) and is dropped when the cow is culled or dies.
-- The owner hands out the doses due together as one vaccine task (work_task_id); a cancelled task gives them back.
CREATE TABLE vaccine_deferrals (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    cattle_id UUID NOT NULL,
    production_batch_id UUID NOT NULL,
    case_id UUID NOT NULL,
    missed_on DATE NOT NULL,
    slot VARCHAR(200) NOT NULL,
    title VARCHAR(120) NOT NULL,
    medication_id UUID REFERENCES medications(id) ON DELETE SET NULL,
    quantity NUMERIC(12, 3),
    unit VARCHAR(20),
    status VARCHAR(10) NOT NULL DEFAULT 'HELD' CHECK (status IN ('HELD', 'DUE', 'DROPPED')),
    due_from DATE,
    work_task_id UUID REFERENCES work_tasks(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id),
    FOREIGN KEY (farm_id, case_id) REFERENCES health_cases(farm_id, id),
    UNIQUE (farm_id, cattle_id, production_batch_id, missed_on, slot),
    CHECK ((status = 'DUE') = (due_from IS NOT NULL))
);
CREATE INDEX idx_vaccine_deferrals_due ON vaccine_deferrals(farm_id, status, due_from);
CREATE INDEX idx_vaccine_deferrals_case ON vaccine_deferrals(farm_id, case_id);
