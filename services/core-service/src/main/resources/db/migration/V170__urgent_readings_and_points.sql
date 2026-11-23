-- Urgent readings (design: docs/superpowers/specs/2026-11-12-khan-cap-va-diem-nhan-vien.md). The server triages every
-- "Cập nhật thông số": readings that look sick are URGENT, and the worker either sends them at once (SEND: the cow is
-- isolated and its case opened before the owner looks) or holds them with a reason (HOLD: the owner decides).
ALTER TABLE work_task_readings
    ADD COLUMN urgency VARCHAR(10) NOT NULL DEFAULT 'NORMAL' CHECK (urgency IN ('NORMAL','URGENT')),
    ADD COLUMN signals JSONB NOT NULL DEFAULT '[]',
    ADD COLUMN choice VARCHAR(10) CHECK (choice IN ('SEND','HOLD')),
    ADD COLUMN worker_reason VARCHAR(500),
    ADD COLUMN home_barn_id UUID,
    ADD COLUMN case_id UUID,
    -- A re-check is triaged too but has no choice: what it finds settles the work it came from.
    ADD CONSTRAINT work_task_readings_choice CHECK (choice IS NULL OR urgency = 'URGENT'),
    ADD CONSTRAINT work_task_readings_reason CHECK (choice IS DISTINCT FROM 'HOLD' OR worker_reason IS NOT NULL),
    ADD FOREIGN KEY (farm_id, home_barn_id) REFERENCES barns(farm_id, id),
    ADD FOREIGN KEY (farm_id, case_id) REFERENCES health_cases(farm_id, id);

-- A re-check the owner's doubt hands out: another person measures the cow again, and what they find settles the work
-- it came from (SEND refused: was it sick after all; HOLD overruled: was the worker right).
CREATE TABLE reading_rechecks (
    work_task_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    origin_task_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    outcome VARCHAR(10) CHECK (outcome IN ('SICK','HEALTHY')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, origin_task_id) REFERENCES work_tasks(farm_id, id),
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id)
);
CREATE UNIQUE INDEX uq_reading_rechecks_origin ON reading_rechecks(farm_id, origin_task_id);

-- The workers' points, one line per cause and never changed: a correction is a new line that reverses an old one.
-- A work gives each kind of line once; plain readings give at most one point per worker, cow and day.
CREATE TABLE worker_points (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    membership_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    cattle_id UUID,
    kind VARCHAR(24) NOT NULL CHECK (kind IN ('READINGS_OK','URGENT_CONFIRMED','RECHECK_CONFIRMED','HELD_WRONG',
        'HELD_REVERSED','LATE_URGENT','LATE_NORMAL')),
    points SMALLINT NOT NULL CHECK (points BETWEEN -2 AND 2 AND points <> 0),
    reason VARCHAR(200) NOT NULL,
    local_date DATE NOT NULL,
    reverses_id UUID REFERENCES worker_points(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY (farm_id, membership_id) REFERENCES farm_memberships(farm_id, id),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id)
);
CREATE UNIQUE INDEX uq_worker_points_task_kind ON worker_points(work_task_id, kind);
CREATE UNIQUE INDEX uq_worker_points_daily_readings ON worker_points(farm_id, membership_id, cattle_id, local_date)
    WHERE kind = 'READINGS_OK';
CREATE INDEX idx_worker_points_month ON worker_points(farm_id, local_date);
