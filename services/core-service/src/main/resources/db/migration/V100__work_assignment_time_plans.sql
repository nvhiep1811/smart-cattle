-- Additive planned occupancy. Never infer an appointment from an old deadline or midnight placeholder.
-- Stable extension schema survives per-test-schema cleanup. Installation needs the migration role only.
CREATE SCHEMA IF NOT EXISTS smartcattle_extensions;
REVOKE CREATE ON SCHEMA smartcattle_extensions FROM PUBLIC;
GRANT USAGE ON SCHEMA smartcattle_extensions TO PUBLIC;
CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA smartcattle_extensions;
DO $$ BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace
                   WHERE e.extname='btree_gist' AND n.nspname='smartcattle_extensions') THEN
        RAISE EXCEPTION 'btree_gist must be provisioned in smartcattle_extensions by the migration operator';
    END IF;
END $$;

CREATE TABLE work_execution_rounds (
    id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
    assigned_membership_id UUID NOT NULL,
    first_date DATE NOT NULL, last_date DATE, start_time TIME NOT NULL,
    duration_minutes INTEGER NOT NULL CHECK(duration_minutes BETWEEN 1 AND 1440), daily BOOLEAN NOT NULL,
    effective_from DATE NOT NULL, version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(farm_id,id),
    FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id),
    CHECK(isfinite(first_date) AND (last_date IS NULL OR (isfinite(last_date) AND last_date>=first_date))),
    CHECK(daily OR (last_date IS NOT NULL AND last_date=first_date)),
    CHECK(isfinite(effective_from) AND effective_from>=first_date AND (last_date IS NULL OR effective_from<=last_date)),
    CHECK(start_time<'24:00:00'::time)
);

CREATE TABLE work_time_plans (
    id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id),
    work_task_id UUID, feeding_schedule_id UUID, care_schedule_id UUID, vaccination_schedule_id UUID,
    assigned_membership_id UUID,
    first_date DATE, last_date DATE, start_time TIME, duration_minutes INTEGER, daily BOOLEAN,
    effective_from DATE NOT NULL, version BIGINT NOT NULL DEFAULT 0 CHECK(version>=0), execution_round_id UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(farm_id,id), UNIQUE(farm_id,work_task_id), UNIQUE(farm_id,feeding_schedule_id),
    UNIQUE(farm_id,care_schedule_id), UNIQUE(farm_id,vaccination_schedule_id),
    FOREIGN KEY(farm_id,work_task_id) REFERENCES work_tasks(farm_id,id),
    FOREIGN KEY(farm_id,feeding_schedule_id) REFERENCES feeding_schedules(farm_id,id),
    FOREIGN KEY(farm_id,care_schedule_id) REFERENCES care_schedules(farm_id,id),
    FOREIGN KEY(farm_id,vaccination_schedule_id) REFERENCES vaccination_schedules(farm_id,id),
    FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id),
    FOREIGN KEY(farm_id,execution_round_id) REFERENCES work_execution_rounds(farm_id,id),
    CHECK(num_nonnulls(work_task_id,feeding_schedule_id,care_schedule_id,vaccination_schedule_id)=1),
    CHECK(execution_round_id IS NULL OR feeding_schedule_id IS NOT NULL),
    CHECK(isfinite(effective_from)),
    CHECK((first_date IS NULL AND last_date IS NULL AND start_time IS NULL AND duration_minutes IS NULL AND daily IS NULL AND execution_round_id IS NULL)
          OR (first_date IS NOT NULL AND start_time IS NOT NULL AND duration_minutes IS NOT NULL AND daily IS NOT NULL
              AND duration_minutes BETWEEN 1 AND 1440 AND start_time<'24:00:00'::time
              AND isfinite(first_date) AND (last_date IS NULL OR (isfinite(last_date) AND last_date>=first_date))
              AND (daily OR (last_date IS NOT NULL AND last_date=first_date))
              AND effective_from>=first_date AND (last_date IS NULL OR effective_from<=last_date)))
);
CREATE INDEX idx_work_time_plan_member ON work_time_plans(farm_id,assigned_membership_id);
CREATE INDEX idx_work_time_plan_round ON work_time_plans(farm_id,execution_round_id) WHERE execution_round_id IS NOT NULL;

CREATE TABLE work_time_slots (
    id UUID PRIMARY KEY, farm_id UUID NOT NULL REFERENCES farms(id), plan_id UUID, round_id UUID,
    assigned_membership_id UUID NOT NULL, occurrence_at TIMESTAMP NOT NULL,
    starts_at TIMESTAMP NOT NULL, ends_at TIMESTAMP NOT NULL,
    state VARCHAR(20) NOT NULL CHECK(state IN ('RESERVED','RELEASED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(), released_at TIMESTAMPTZ,
    UNIQUE(farm_id,id), UNIQUE(farm_id,plan_id,occurrence_at), UNIQUE(farm_id,round_id,occurrence_at),
    FOREIGN KEY(farm_id,plan_id) REFERENCES work_time_plans(farm_id,id),
    FOREIGN KEY(farm_id,round_id) REFERENCES work_execution_rounds(farm_id,id),
    FOREIGN KEY(farm_id,assigned_membership_id) REFERENCES farm_memberships(farm_id,id),
    CHECK(num_nonnulls(plan_id,round_id)=1),
    CHECK(isfinite(occurrence_at) AND isfinite(starts_at) AND isfinite(ends_at)
          AND ends_at>starts_at AND ends_at<=starts_at+interval '24 hours'),
    CONSTRAINT ex_work_time_member_no_overlap EXCLUDE USING gist (
        farm_id smartcattle_extensions.gist_uuid_ops WITH =,
        assigned_membership_id smartcattle_extensions.gist_uuid_ops WITH =,
        tsrange(starts_at,ends_at,'[)') WITH &&
    ) WHERE (state='RESERVED')
);
CREATE INDEX idx_work_time_slot_member_window ON work_time_slots(farm_id,assigned_membership_id,starts_at,ends_at);

ALTER TABLE work_tasks
    ADD COLUMN time_slot_id UUID,
    ADD COLUMN timing_state VARCHAR(20) NOT NULL DEFAULT 'UNSCHEDULED',
    ADD COLUMN planned_starts_at TIMESTAMP,
    ADD COLUMN planned_ends_at TIMESTAMP,
    ADD CONSTRAINT fk_work_task_time_slot FOREIGN KEY(farm_id,time_slot_id) REFERENCES work_time_slots(farm_id,id),
    ADD CONSTRAINT ck_work_task_timing_state CHECK(timing_state IN ('UNSCHEDULED','RESERVED','RELEASED','REPLAN_REQUIRED')),
    ADD CONSTRAINT ck_work_task_timing_snapshot CHECK(
        (planned_starts_at IS NULL AND planned_ends_at IS NULL AND time_slot_id IS NULL AND timing_state IN ('UNSCHEDULED','REPLAN_REQUIRED'))
        OR (planned_starts_at IS NOT NULL AND planned_ends_at IS NOT NULL AND time_slot_id IS NOT NULL
            AND isfinite(planned_starts_at) AND isfinite(planned_ends_at)
            AND planned_ends_at>planned_starts_at AND planned_ends_at<=planned_starts_at+interval '24 hours')
    );
