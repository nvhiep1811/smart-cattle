-- A treatment protocol applied to a sick cow's case: a copy of the template as applied, its doses worked out from the
-- cow's last weighing, day 1 on start_date. One plan in force per case; a new round ends the one before.
CREATE TABLE cattle_treatment_plans (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    case_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    template_id UUID REFERENCES care_templates(id) ON DELETE SET NULL,
    template_name VARCHAR(150) NOT NULL,
    disease VARCHAR(120),
    contagious BOOLEAN NOT NULL DEFAULT false,
    start_date DATE NOT NULL,
    length_days INTEGER NOT NULL CHECK (length_days BETWEEN 1 AND 366),
    assess_day INTEGER NOT NULL CHECK (assess_day >= 1 AND assess_day <= length_days),
    weight_kg NUMERIC(8, 2),
    tasks JSONB NOT NULL,
    applied_by UUID REFERENCES users(id),
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    ended_at TIMESTAMPTZ,
    FOREIGN KEY (farm_id, case_id) REFERENCES health_cases(farm_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX uq_treatment_plan_in_force ON cattle_treatment_plans(case_id) WHERE ended_at IS NULL;

-- A work task handed out from a case's plan: the case, the plan day and the task's slot ("HH:MM|title").
ALTER TABLE work_task_specs ADD COLUMN case_id UUID REFERENCES health_cases(id) ON DELETE SET NULL;
CREATE INDEX idx_work_task_specs_case ON work_task_specs(case_id, plan_date) WHERE case_id IS NOT NULL;
