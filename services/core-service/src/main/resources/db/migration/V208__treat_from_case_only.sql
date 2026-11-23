-- Điều trị is the protocol applied to a cow's case (design: điều trị chỉ từ sổ bệnh, 2026-11-14): its days' doses by
-- weight, written into the case once done. It is never other work or a lot's plan item (a lot's medicine is Tẩy giun,
-- thuốc định kỳ). Cách ly, tái nhập (iso), a kind that moved nobody, is gone: a cow goes into or out of isolation by a
-- move (Chuyển chuồng, a case's separation or walk-back).

-- Work of those kinds outside a case, not started yet, goes (none were ever handed out on dev).
-- Keep intermediate objects private to the migrator and remove them in this transaction.
CREATE SCHEMA sc_migration_v208;

CREATE TABLE sc_migration_v208.gone AS
    SELECT s.work_task_id AS id FROM work_task_specs s JOIN work_tasks w ON w.farm_id = s.farm_id AND w.id = s.work_task_id
    WHERE w.status = 'PLANNED' AND s.review_state = 'OPEN'
      AND (s.task_type = 'iso' OR (s.task_type = 'treat' AND s.case_id IS NULL))
      AND NOT EXISTS (SELECT 1 FROM worker_points p WHERE p.work_task_id = w.id);
DELETE FROM notifications WHERE related_resource_id IN (SELECT id FROM sc_migration_v208.gone);
DELETE FROM sync_change_logs WHERE entity_id IN (SELECT id FROM sc_migration_v208.gone);
DELETE FROM operations_audit_logs WHERE source_id IN (SELECT id FROM sc_migration_v208.gone);
DELETE FROM vaccine_deferrals WHERE work_task_id IN (SELECT id FROM sc_migration_v208.gone);
UPDATE work_tasks SET time_slot_id = NULL, execution_round_id = NULL, planned_starts_at = NULL, planned_ends_at = NULL,
    timing_state = 'UNSCHEDULED' WHERE id IN (SELECT id FROM sc_migration_v208.gone);
DELETE FROM work_time_plan_history WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v208.gone));
DELETE FROM work_time_slots WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v208.gone));
DELETE FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v208.gone);
DELETE FROM work_tasks WHERE id IN (SELECT id FROM sc_migration_v208.gone);
DROP TABLE sc_migration_v208.gone;

-- A lot's plans and methods: their treat items become the lot's periodic medicine; iso items go everywhere.
UPDATE care_templates SET tasks = (SELECT coalesce(jsonb_agg(CASE WHEN t->>'type' = 'treat'
                                          THEN t || '{"type": "deworm"}'::jsonb ELSE t END), '[]'::jsonb)
                                   FROM jsonb_array_elements(tasks) t WHERE coalesce(t->>'type', '') <> 'iso'),
                          updated_at = now()
    WHERE scope = 'LOT' AND EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' IN ('treat', 'iso'));
UPDATE production_batch_care_plans SET tasks = (SELECT coalesce(jsonb_agg(CASE WHEN t->>'type' = 'treat'
                                                   THEN t || '{"type": "deworm"}'::jsonb ELSE t END), '[]'::jsonb)
                                                FROM jsonb_array_elements(tasks) t WHERE coalesce(t->>'type', '') <> 'iso')
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' IN ('treat', 'iso'));
UPDATE care_templates SET tasks = (SELECT coalesce(jsonb_agg(t), '[]'::jsonb) FROM jsonb_array_elements(tasks) t
                                   WHERE coalesce(t->>'type', '') <> 'iso'), updated_at = now()
    WHERE scope = 'CATTLE' AND EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'iso');
UPDATE cattle_treatment_plans SET tasks = (SELECT coalesce(jsonb_agg(t), '[]'::jsonb) FROM jsonb_array_elements(tasks) t
                                           WHERE coalesce(t->>'type', '') <> 'iso')
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'iso');

-- New work: no iso, and Điều trị only of a case (work done before keeps what it was, for the record).
ALTER TABLE work_task_specs ADD CONSTRAINT ck_spec_treat_of_case
    CHECK (task_type <> 'iso' AND (task_type <> 'treat' OR case_id IS NOT NULL)) NOT VALID;

DROP SCHEMA sc_migration_v208;
