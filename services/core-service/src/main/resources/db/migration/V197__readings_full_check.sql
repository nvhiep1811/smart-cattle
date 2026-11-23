-- "Cập nhật thông số" is a full check of the cow every time: its temperature, its weight and its condition (Khoẻ or
-- the signs it shows, V196), with its skin photographed (one AI scan at least, five photos at most, AI and plain
-- together; held by the service, as the photos live in their own tables). Readings kept before were not full checks:
-- they are marked so (full_check false) and keep moving through review as they are; sent again, they are full.
ALTER TABLE work_task_readings ADD COLUMN full_check BOOLEAN NOT NULL DEFAULT true;
UPDATE work_task_readings SET full_check = false;
ALTER TABLE work_task_readings ADD CONSTRAINT ck_readings_full_check
    CHECK (NOT full_check OR (temperature IS NOT NULL AND weight_kg IS NOT NULL AND healthy IS NOT NULL));
