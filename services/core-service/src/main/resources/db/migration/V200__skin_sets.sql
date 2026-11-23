-- A cow's skin set, the same at its intake and in every "Cập nhật thông số": four plain photos of the whole cow, one
-- from each side (Trái, Trước, Phải, Sau), and two AI scans of its skin up close, each pinned on the side photo it was
-- taken on (where: x, y as fractions of that photo's width and height, 0 at its left and top). One photo per side, two
-- close-ups; the service holds the counts and that a close-up's side is photographed (under the farm lock), the tables
-- hold the shape of each photo (a NULL pin would pass a bare BETWEEN, so it is named NOT NULL).
CREATE DOMAIN skin_side AS VARCHAR(5) CHECK (VALUE IN ('LEFT', 'FRONT', 'RIGHT', 'REAR'));

-- Intake: photos taken before sets (framed false) keep their shape and are shown as they are.
ALTER TABLE intake_line_scans
    ADD COLUMN framed BOOLEAN NOT NULL DEFAULT true,
    ADD COLUMN angle skin_side,
    ADD COLUMN side skin_side,
    ADD COLUMN pin_x NUMERIC(4, 3),
    ADD COLUMN pin_y NUMERIC(4, 3);
UPDATE intake_line_scans SET framed = false;
ALTER TABLE intake_line_scans ADD CONSTRAINT ck_intake_scan_frame CHECK (
    (NOT framed AND angle IS NULL AND side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
    OR (framed AND kind = 'PHOTO' AND angle IS NOT NULL AND side IS NULL AND pin_x IS NULL AND pin_y IS NULL)
    OR (framed AND kind = 'AI' AND angle IS NULL AND side IS NOT NULL AND pin_x IS NOT NULL AND pin_y IS NOT NULL
        AND pin_x BETWEEN 0 AND 1 AND pin_y BETWEEN 0 AND 1));
CREATE UNIQUE INDEX uq_intake_scan_angle ON intake_line_scans(line_id, angle) WHERE angle IS NOT NULL;

-- Readings: the side photos are sent before the readings, like its AI scans, and the readings carry the whole set at
-- once. A side photo not sent yet expires (expires_at): its row goes and its file is queued for deletion. Sent, it is in
-- the readings work; sent again after the owner returned it, the set taken before is kept but replaced (replaced_at).
CREATE TABLE reading_side_photos (
    id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    cattle_id UUID NOT NULL,
    angle skin_side NOT NULL,
    object_key VARCHAR(300) NOT NULL,
    media_type VARCHAR(20) NOT NULL,
    taken_at TIMESTAMP NOT NULL,
    taken_by UUID NOT NULL,
    expires_at TIMESTAMP,
    work_task_id UUID,
    replaced_at TIMESTAMP,
    FOREIGN KEY (farm_id, cattle_id) REFERENCES cattle(farm_id, id),
    FOREIGN KEY (farm_id, taken_by) REFERENCES farm_memberships(farm_id, user_id),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id),
    CONSTRAINT ck_side_photo_sent CHECK (
        (work_task_id IS NULL AND expires_at IS NOT NULL AND replaced_at IS NULL)
        OR (work_task_id IS NOT NULL AND expires_at IS NULL))
);
CREATE UNIQUE INDEX uq_side_photo_in_set ON reading_side_photos(work_task_id, angle)
    WHERE work_task_id IS NOT NULL AND replaced_at IS NULL;
CREATE INDEX idx_side_photos_expiry ON reading_side_photos(expires_at) WHERE work_task_id IS NULL;

-- Where each AI scan of a readings work was taken: pinned on the side photo of its side.
CREATE TABLE reading_close_ups (
    diagnosis_id UUID PRIMARY KEY,
    farm_id UUID NOT NULL,
    work_task_id UUID NOT NULL,
    side skin_side NOT NULL,
    pin_x NUMERIC(4, 3) NOT NULL CHECK (pin_x BETWEEN 0 AND 1),
    pin_y NUMERIC(4, 3) NOT NULL CHECK (pin_y BETWEEN 0 AND 1),
    replaced_at TIMESTAMP,
    FOREIGN KEY (farm_id, diagnosis_id) REFERENCES diagnosis_records(farm_id, id),
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id)
);
CREATE INDEX idx_close_ups_task ON reading_close_ups(farm_id, work_task_id);
