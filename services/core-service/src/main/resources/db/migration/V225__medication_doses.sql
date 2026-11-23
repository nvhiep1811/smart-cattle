-- Bán bò · thời gian phân rã thuốc: every drug a cow was given by handed-in work (Tiêm phòng, Tẩy giun, Tiêm bù),
-- one row per cow per task, with the drug's withdrawal days as they were when given (NULL = unknown, blocks a sale).
-- Case treatments stay in treatment_records; the sale check reads both.
ALTER TABLE work_task_specs ADD COLUMN medication_id UUID;
ALTER TABLE work_task_specs ADD CONSTRAINT fk_work_task_specs_medication
    FOREIGN KEY (farm_id, medication_id) REFERENCES medications(farm_id, id);

CREATE TABLE medication_doses (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    cattle_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    source VARCHAR(10) NOT NULL CHECK (source IN ('VACCINE', 'DEWORM', 'CATCH_UP')),
    medication_id UUID,
    medication_name VARCHAR(150) NOT NULL CHECK (length(trim(medication_name)) > 0),
    withdrawal_period_days INTEGER CHECK (withdrawal_period_days >= 0),
    given_at TIMESTAMP NOT NULL,
    created_by UUID NOT NULL REFERENCES users(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, work_task_id, cattle_id),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, medication_id) REFERENCES medications(farm_id, id)
);
CREATE INDEX idx_medication_doses_cattle ON medication_doses(farm_id, cattle_id, given_at);
