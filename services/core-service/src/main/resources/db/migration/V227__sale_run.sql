-- Bán bò · Cân & giao bò: the sale run is done cow by cow, each cow its full readings. A cow whose readings are fine goes
-- on the truck then (boarded_at); a cow is sold at the time it boarded (cattle_sale_items.sold_at, NULL for a sale made
-- at one time). A buyer who never came excuses the run's lateness on its own (BUYER_LATE).
ALTER TABLE work_task_targets ADD COLUMN boarded_at TIMESTAMP;
ALTER TABLE work_task_targets ADD CONSTRAINT work_task_targets_boarded CHECK (boarded_at IS NULL OR done_at IS NOT NULL);

ALTER TABLE cattle_sale_items ADD COLUMN sold_at TIMESTAMP;

ALTER TABLE work_task_specs DROP CONSTRAINT work_task_specs_late_excuse_reason_check;
ALTER TABLE work_task_specs ADD CONSTRAINT work_task_specs_late_excuse_reason_check
    CHECK (late_excuse_reason IN ('WEATHER','CALVING','EMERGENCY','EARLIER_WORK','OTHER','BUYER_LATE'));
