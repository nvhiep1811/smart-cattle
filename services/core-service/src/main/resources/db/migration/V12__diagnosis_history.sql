-- Permanent history is created only after the user explicitly confirms Save in UC10.
ALTER TABLE diagnosis_previews ADD COLUMN image_object_key VARCHAR(512);
UPDATE diagnosis_previews
SET image_object_key = 'farms/' || farm_id || '/diagnosis-previews/' || id || '/' || image_sha256 ||
    CASE WHEN media_type = 'image/jpeg' THEN '.jpg' ELSE '.png' END
WHERE image_object_key IS NULL;
ALTER TABLE diagnosis_previews ALTER COLUMN image_object_key SET NOT NULL;
ALTER TABLE diagnosis_previews ADD CONSTRAINT ck_diagnosis_preview_object_key
    CHECK (image_object_key ~ '^farms/[0-9a-f-]+/diagnosis-previews/[0-9a-f-]+/[0-9a-f]{64}[.](png|jpg)$');

CREATE TABLE diagnosis_records (
 id UUID PRIMARY KEY,
 farm_id UUID NOT NULL REFERENCES farms(id),
 cattle_id UUID NOT NULL,
 preview_id UUID NOT NULL,
 created_by UUID NOT NULL REFERENCES users(id),
 image_object_key VARCHAR(512) NOT NULL,
 media_type VARCHAR(30) NOT NULL CHECK (media_type IN ('image/png','image/jpeg')),
 predicted_label VARCHAR(20) NOT NULL CHECK (predicted_label IN ('LSD','HEALTHY')),
 confidence NUMERIC(6,3) NOT NULL CHECK (confidence >= 0 AND confidence <= 100),
 model_version VARCHAR(100) NOT NULL CHECK (length(trim(model_version)) > 0),
 disease_name VARCHAR(200) NOT NULL CHECK (length(trim(disease_name)) > 0),
 description VARCHAR(2000) NOT NULL CHECK (length(trim(description)) > 0),
 is_healthy BOOLEAN NOT NULL,
 processing_time_ms NUMERIC(20,3) NOT NULL CHECK (processing_time_ms >= 0),
 disclaimer VARCHAR(2000) NOT NULL CHECK (length(trim(disclaimer)) > 0),
 analyzed_at TIMESTAMPTZ NOT NULL,
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 UNIQUE(farm_id,id), UNIQUE(farm_id,preview_id),
 FOREIGN KEY(farm_id,cattle_id) REFERENCES cattle(farm_id,id),
 FOREIGN KEY(farm_id,preview_id) REFERENCES diagnosis_previews(farm_id,id),
 CHECK (is_healthy = (predicted_label = 'HEALTHY'))
);
CREATE INDEX idx_diagnosis_records_cattle ON diagnosis_records(farm_id,cattle_id,analyzed_at,id);
CREATE INDEX idx_diagnosis_records_created_by ON diagnosis_records(farm_id,created_by,analyzed_at,id);
