-- A lot's keepers (người phụ trách): one or two field workers, the first the primary, over a span of days. The lot's
-- care plan is handed out to the keepers of each day; a change of keepers from a date closes the old rows the day before.
CREATE TABLE lot_keepers (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL REFERENCES farms(id),
    production_batch_id UUID NOT NULL,
    membership_id UUID NOT NULL REFERENCES farm_memberships(id),
    role VARCHAR(10) NOT NULL CHECK (role IN ('PRIMARY', 'HELPER')),
    from_date DATE NOT NULL,
    to_date DATE,
    created_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (to_date IS NULL OR to_date >= from_date),
    FOREIGN KEY (farm_id, production_batch_id) REFERENCES production_batches(farm_id, id) ON DELETE CASCADE
);
CREATE INDEX idx_lot_keepers_lot ON lot_keepers(farm_id, production_batch_id, from_date);

-- One task shared by a lot's two keepers: the assignee does it, the helpers see it and may do it too; it is done once.
ALTER TABLE work_task_specs ADD COLUMN helper_membership_ids UUID[] NOT NULL DEFAULT '{}';
