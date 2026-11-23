-- Tiêu huỷ is the one way a cow leaves the farm sick or dead (design: chết là một lý do của tiêu huỷ, 2026-11-14): only
-- a cow of the case book is culled, its reason said when the case closes, and the work given from that case. Bò chết
-- (dead), a kind that recorded nothing, is gone; Tiêu huỷ is never other work or a plan item.

-- Work of the old kind not started yet, and plan items naming either, go (none were ever handed out on dev).
-- Keep intermediate objects private to the migrator and remove them in this transaction.
CREATE SCHEMA sc_migration_v207;

CREATE TABLE sc_migration_v207.gone AS
    SELECT s.work_task_id AS id FROM work_task_specs s JOIN work_tasks w ON w.farm_id = s.farm_id AND w.id = s.work_task_id
    WHERE w.status = 'PLANNED' AND s.review_state = 'OPEN'
      AND (s.task_type = 'dead' OR (s.task_type = 'cull' AND s.case_id IS NULL))
      AND NOT EXISTS (SELECT 1 FROM worker_points p WHERE p.work_task_id = w.id);
DELETE FROM notifications WHERE related_resource_id IN (SELECT id FROM sc_migration_v207.gone);
DELETE FROM sync_change_logs WHERE entity_id IN (SELECT id FROM sc_migration_v207.gone);
DELETE FROM operations_audit_logs WHERE source_id IN (SELECT id FROM sc_migration_v207.gone);
DELETE FROM vaccine_deferrals WHERE work_task_id IN (SELECT id FROM sc_migration_v207.gone);
UPDATE work_tasks SET time_slot_id = NULL, execution_round_id = NULL, planned_starts_at = NULL, planned_ends_at = NULL,
    timing_state = 'UNSCHEDULED' WHERE id IN (SELECT id FROM sc_migration_v207.gone);
DELETE FROM work_time_plan_history WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v207.gone));
DELETE FROM work_time_slots WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v207.gone));
DELETE FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v207.gone);
DELETE FROM work_tasks WHERE id IN (SELECT id FROM sc_migration_v207.gone);
DROP TABLE sc_migration_v207.gone;

UPDATE care_templates SET tasks = (SELECT coalesce(jsonb_agg(t), '[]'::jsonb) FROM jsonb_array_elements(tasks) t
                                   WHERE coalesce(t->>'type', '') NOT IN ('dead', 'cull')), updated_at = now()
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' IN ('dead', 'cull'));
UPDATE production_batch_care_plans SET tasks = (SELECT coalesce(jsonb_agg(t), '[]'::jsonb) FROM jsonb_array_elements(tasks) t
                                                WHERE coalesce(t->>'type', '') NOT IN ('dead', 'cull'))
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' IN ('dead', 'cull'));
UPDATE cattle_treatment_plans SET tasks = (SELECT coalesce(jsonb_agg(t), '[]'::jsonb) FROM jsonb_array_elements(tasks) t
                                           WHERE coalesce(t->>'type', '') NOT IN ('dead', 'cull'))
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' IN ('dead', 'cull'));

-- New work: no Bò chết, and Tiêu huỷ only of a case (work done before keeps what it was, for the record).
ALTER TABLE work_task_specs ADD CONSTRAINT ck_spec_cull_of_case
    CHECK (task_type <> 'dead' AND (task_type <> 'cull' OR case_id IS NOT NULL)) NOT VALID;

DROP SCHEMA sc_migration_v207;
