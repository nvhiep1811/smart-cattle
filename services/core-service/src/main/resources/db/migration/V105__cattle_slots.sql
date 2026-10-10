-- Each animal in a tie-stall or pen barn stands in one numbered slot, counted row by row from 1
-- (row = (slot_no - 1) / slots_per_row). Group housing has no slots. Movements remember the slot they led to.
ALTER TABLE cattle
    ADD COLUMN slot_no SMALLINT CHECK (slot_no >= 1),
    ADD CONSTRAINT cattle_slot_needs_barn CHECK (slot_no IS NULL OR barn_id IS NOT NULL);

-- One active animal per slot; sold, exited or deleted cattle free theirs.
CREATE UNIQUE INDEX uq_cattle_barn_slot ON cattle(farm_id, barn_id, slot_no)
    WHERE slot_no IS NOT NULL AND status = 'ACTIVE' AND deleted_at IS NULL;

ALTER TABLE cattle_movement_records ADD COLUMN to_slot_no SMALLINT CHECK (to_slot_no >= 1);

-- Cattle already in tie-stall or pen barns take slots in code order (capacity already covers occupancy).
UPDATE cattle c SET slot_no = s.slot_no
FROM (
    SELECT c2.id, row_number() OVER (PARTITION BY c2.farm_id, c2.barn_id ORDER BY c2.code, c2.id) AS slot_no
    FROM cattle c2 JOIN barns b ON b.farm_id = c2.farm_id AND b.id = c2.barn_id
    WHERE b.layout_type IN ('TIE_STALL', 'PEN') AND c2.status = 'ACTIVE' AND c2.deleted_at IS NULL
) s
WHERE c.id = s.id;
