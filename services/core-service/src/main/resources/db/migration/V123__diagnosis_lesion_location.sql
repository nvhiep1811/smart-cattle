-- Where on the animal a skin scan was taken: the field worker taps the cow's side view in the app after scanning.
ALTER TABLE diagnosis_records
    ADD COLUMN body_side VARCHAR(5) CHECK (body_side IN ('LEFT','RIGHT')),
    ADD COLUMN body_region VARCHAR(10)
        CHECK (body_region IN ('HEAD','NECK','SHOULDER','BACK','FLANK','BELLY','RUMP','LEG','TAIL')),
    ADD COLUMN body_x NUMERIC(4,3) CHECK (body_x BETWEEN 0 AND 1),
    ADD COLUMN body_y NUMERIC(4,3) CHECK (body_y BETWEEN 0 AND 1),
    ADD COLUMN located_by UUID REFERENCES users(id),
    ADD COLUMN located_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_diagnosis_location_complete CHECK (
        (body_side IS NULL AND body_region IS NULL AND body_x IS NULL AND body_y IS NULL
            AND located_by IS NULL AND located_at IS NULL)
        OR (body_side IS NOT NULL AND body_region IS NOT NULL AND body_x IS NOT NULL AND body_y IS NOT NULL
            AND located_by IS NOT NULL AND located_at IS NOT NULL));
