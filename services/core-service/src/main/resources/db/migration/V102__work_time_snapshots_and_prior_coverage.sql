-- New writes capture plan identity/version; never fabricate these facts for legacy tasks.
ALTER TABLE work_tasks
    ADD COLUMN time_plan_version BIGINT CHECK(time_plan_version>0),
    ADD COLUMN execution_round_id UUID,
    ADD CONSTRAINT fk_work_task_execution_round FOREIGN KEY(farm_id,execution_round_id)
        REFERENCES work_execution_rounds(farm_id,id);

-- Bounded prior coverage is retained only by explicit future-effective repair/grouping.
-- Nullable membership records explicitly unassigned coverage, not an inferred reservation.
CREATE TABLE work_time_plan_history (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    plan_id UUID NOT NULL,
    assigned_membership_id UUID,
    first_date DATE NOT NULL,
    last_date DATE NOT NULL,
    start_time TIME NOT NULL,
    duration_minutes INTEGER NOT NULL CHECK(duration_minutes BETWEEN 1 AND 1440),
    daily BOOLEAN NOT NULL,
    execution_round_id UUID,
    version BIGINT NOT NULL CHECK(version>0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(farm_id,plan_id,version),
    FOREIGN KEY(farm_id,plan_id) REFERENCES work_time_plans(farm_id,id),
    FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id),
    FOREIGN KEY(farm_id,execution_round_id) REFERENCES work_execution_rounds(farm_id,id),
    CHECK(isfinite(first_date) AND isfinite(last_date) AND last_date>=first_date
          AND (daily OR first_date=last_date) AND start_time<'24:00:00'::time)
);
CREATE INDEX idx_work_time_history_member ON work_time_plan_history(farm_id,assigned_membership_id,first_date,last_date);
CREATE INDEX idx_work_time_history_plan ON work_time_plan_history(farm_id,plan_id,first_date,last_date);
