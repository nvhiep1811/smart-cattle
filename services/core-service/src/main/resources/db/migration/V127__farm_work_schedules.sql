-- UC03 1.2: the farm's working day for field staff, one shift with breaks inside it, in farm-local time.
-- A farm without a row has no schedule yet; clients then show no work/break status.
CREATE TABLE farm_work_schedules (
    farm_id UUID PRIMARY KEY REFERENCES farms(id),
    starts_at TIME NOT NULL,
    ends_at TIME NOT NULL,
    updated_by UUID NOT NULL REFERENCES users(id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (starts_at < ends_at)
);

-- Breaks belong to the schedule and go with it; overlap and containment are checked by the service.
CREATE TABLE farm_work_breaks (
    farm_id UUID NOT NULL REFERENCES farm_work_schedules(farm_id) ON DELETE CASCADE,
    starts_at TIME NOT NULL,
    ends_at TIME NOT NULL,
    PRIMARY KEY (farm_id, starts_at),
    CHECK (starts_at < ends_at)
);
