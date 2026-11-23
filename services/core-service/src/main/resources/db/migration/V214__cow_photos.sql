-- Tắm and Cắt móng are done cow by cow, each cow photographed (design 2026-11-15): a photo set of the task's photo step
-- may belong to one cow of the task.
ALTER TABLE work_task_evidence_files ADD COLUMN cattle_id UUID REFERENCES cattle(id) ON DELETE SET NULL;
CREATE INDEX idx_work_task_evidence_files_cattle ON work_task_evidence_files(work_task_id, cattle_id) WHERE cattle_id IS NOT NULL;
