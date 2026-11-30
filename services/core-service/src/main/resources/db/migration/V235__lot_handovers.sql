-- Bàn giao lô (spec docs/superpowers/specs/2026-11-29-ban-giao-lo-design.md): changing a lot's keepers is one handover,
-- done whole or not at all, and what became of each of the lot's tasks is kept.
CREATE TABLE lot_handovers (
    id                  UUID        PRIMARY KEY,
    farm_id             UUID        NOT NULL,
    production_batch_id UUID        NOT NULL,
    from_members        UUID[]      NOT NULL DEFAULT '{}',
    to_members          UUID[]      NOT NULL,
    from_date           DATE        NOT NULL,
    overdue_policy      VARCHAR(4)  NOT NULL CHECK (overdue_policy IN ('KEEP', 'MOVE')),
    reason              VARCHAR(16) NOT NULL DEFAULT 'CHANGE' CHECK (reason IN ('CHANGE', 'OFFBOARD')),
    moved               INT         NOT NULL DEFAULT 0,
    kept                INT         NOT NULL DEFAULT 0,
    shared              INT         NOT NULL DEFAULT 0,
    left_for_owner      INT         NOT NULL DEFAULT 0,
    created_by          UUID,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (farm_id, id),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_lot_handovers_lot ON lot_handovers(farm_id, production_batch_id, created_at);

-- One row a task of the lot the handover looked at; a later take-back by the old keeper adds its own row.
CREATE TABLE lot_handover_items (
    id                UUID        PRIMARY KEY,
    handover_id       UUID        NOT NULL,
    farm_id           UUID        NOT NULL,
    work_task_id      UUID        NOT NULL,
    from_membership   UUID,
    to_membership     UUID,
    outcome           VARCHAR(16) NOT NULL CHECK (outcome IN
        ('MOVED', 'SHARED', 'KEPT_STARTED', 'KEPT_OVERDUE', 'KEPT_ASSIGNED', 'LEFT_BUSY', 'TAKEN_BACK')),
    task_version      BIGINT      NOT NULL,
    recorded_at       TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (farm_id, handover_id) REFERENCES lot_handovers(farm_id, id) ON DELETE CASCADE,
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX ix_lot_handover_items_task ON lot_handover_items(farm_id, work_task_id, recorded_at DESC);

-- One worker keeps one running lot at a time (spec #1). The service says so first, by name; this is the last guard.
CREATE FUNCTION lot_keepers_one_lot() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM lot_keepers k JOIN production_batches p ON p.farm_id = k.farm_id AND p.id = k.production_batch_id
        WHERE k.farm_id = NEW.farm_id AND k.membership_id = NEW.membership_id AND k.id <> NEW.id
          AND k.production_batch_id <> NEW.production_batch_id AND p.status = 'ACTIVE'
          AND daterange(k.from_date, k.to_date, '[]') && daterange(NEW.from_date, NEW.to_date, '[]')) THEN
        RAISE EXCEPTION 'KEEPER_TAKEN: a worker keeps one running lot at a time' USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_lot_keepers_one_lot BEFORE INSERT OR UPDATE OF membership_id, from_date, to_date, production_batch_id
    ON lot_keepers FOR EACH ROW EXECUTE FUNCTION lot_keepers_one_lot();
