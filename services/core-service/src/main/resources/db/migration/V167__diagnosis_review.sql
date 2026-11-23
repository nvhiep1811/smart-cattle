-- A worker's skin scan sent to the owner: it is kept with its image but stays out of the cow's record until the owner
-- accepts the work it was handed in with; a refused one never enters it. Scans saved before, or by the owner, count.
ALTER TABLE diagnosis_records
    ADD COLUMN review_state VARCHAR(10) NOT NULL DEFAULT 'ACCEPTED'
        CHECK (review_state IN ('PENDING','ACCEPTED','REJECTED')),
    ADD COLUMN work_task_id UUID;
ALTER TABLE diagnosis_records ADD CONSTRAINT fk_diagnosis_records_work_task
    FOREIGN KEY (farm_id, work_task_id) REFERENCES work_tasks(farm_id, id);
CREATE INDEX idx_diagnosis_records_work_task ON diagnosis_records(farm_id, work_task_id) WHERE work_task_id IS NOT NULL;
