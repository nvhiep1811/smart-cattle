-- Worker → owner typed requests (move, isolation, supply). The owner's decision reuses existing
-- owner-only commands (work task creation, cattle movement); this table only tracks the request.
CREATE TABLE field_requests (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    requested_by UUID NOT NULL REFERENCES users(id),
    requester_membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    request_type VARCHAR(20) NOT NULL CHECK (request_type IN ('CATTLE_MOVE','ISOLATION','SUPPLY')),
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING'
        CHECK (status IN ('PENDING','ASSIGNED','COMPLETED','REJECTED','CANCELLED')),
    urgency VARCHAR(10) NOT NULL CHECK (urgency IN ('NORMAL','HIGH','URGENT')),
    reason VARCHAR(500) NOT NULL CHECK (length(btrim(reason)) > 0),
    to_barn_id UUID,
    already_moved_at TIMESTAMP,
    supply_name VARCHAR(120),
    supply_quantity NUMERIC(12,2),
    supply_unit VARCHAR(20),
    decision VARCHAR(20) CHECK (decision IN ('ASSIGN_TASK','RECORD','ORDER','REJECT','CANCEL')),
    decision_note VARCHAR(500),
    decided_by UUID REFERENCES users(id),
    decided_at TIMESTAMPTZ,
    work_task_id UUID REFERENCES work_tasks(id),
    recorded_moved_at TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    version BIGINT NOT NULL DEFAULT 0,
    UNIQUE (farm_id, id),
    CONSTRAINT fk_field_request_barn FOREIGN KEY (farm_id, to_barn_id) REFERENCES barns(farm_id, id),
    CONSTRAINT ck_field_request_shape CHECK (
        (request_type IN ('CATTLE_MOVE','ISOLATION') AND to_barn_id IS NOT NULL
            AND supply_name IS NULL AND supply_quantity IS NULL AND supply_unit IS NULL)
        OR (request_type = 'SUPPLY' AND to_barn_id IS NULL AND already_moved_at IS NULL
            AND length(btrim(supply_name)) > 0 AND supply_quantity > 0 AND length(btrim(supply_unit)) > 0)),
    CONSTRAINT ck_field_request_decision CHECK (
        (status = 'PENDING' AND decision IS NULL AND decided_at IS NULL)
        OR (status <> 'PENDING' AND decision IS NOT NULL AND decided_at IS NOT NULL)),
    -- decision records how the owner decided; an assigned request keeps ASSIGN_TASK after it is recorded.
    CONSTRAINT ck_field_request_task CHECK (
        (decision = 'ASSIGN_TASK' AND work_task_id IS NOT NULL)
        OR (decision IS DISTINCT FROM 'ASSIGN_TASK' AND work_task_id IS NULL)),
    CONSTRAINT ck_field_request_recorded CHECK (
        recorded_moved_at IS NULL OR (status = 'COMPLETED' AND request_type IN ('CATTLE_MOVE','ISOLATION')))
);

CREATE TABLE field_request_cattle (
    field_request_id UUID NOT NULL,
    farm_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    from_barn_id UUID,
    PRIMARY KEY (field_request_id, cattle_id),
    CONSTRAINT fk_field_request_cattle_request FOREIGN KEY (farm_id, field_request_id)
        REFERENCES field_requests(farm_id, id) ON DELETE CASCADE,
    CONSTRAINT fk_field_request_cattle_cattle FOREIGN KEY (cattle_id) REFERENCES cattle(id)
);

CREATE INDEX idx_field_requests_farm_status ON field_requests (farm_id, status, created_at DESC, id DESC);
CREATE INDEX idx_field_requests_requester ON field_requests (farm_id, requested_by, created_at DESC, id DESC);
CREATE INDEX idx_field_request_cattle_cattle ON field_request_cattle (farm_id, cattle_id);
