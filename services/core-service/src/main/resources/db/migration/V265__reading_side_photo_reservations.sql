-- Reserve quota before remote I/O. Existing rows have no recorded size; count the old 5 MiB ceiling.
ALTER TABLE reading_side_photos
    ADD COLUMN request_key VARCHAR(128),
    ADD COLUMN encoded_bytes INTEGER NOT NULL DEFAULT 5242880 CHECK (encoded_bytes BETWEEN 1 AND 5242880),
    ADD COLUMN uploading BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT ck_side_photo_upload CHECK (NOT uploading OR work_task_id IS NULL);

CREATE UNIQUE INDEX uq_side_photo_request ON reading_side_photos(farm_id, taken_by, request_key)
    WHERE request_key IS NOT NULL;
CREATE INDEX idx_side_photo_pending ON reading_side_photos(farm_id, taken_by)
    INCLUDE (encoded_bytes) WHERE work_task_id IS NULL;
