-- Đo đếm is two kinds of work (design: một loại cập nhật thông số, 2026-11-14): Cập nhật thông số (readings), the full
-- check of each cow, one ticket per cow held for the owner, given for one cow, some or a lot; and Kiểm tra đàn
-- (herdcheck), a lot's cows looked over one by one. Đo nhiệt (temp), Cân định kỳ (weigh), Quét da AI (skin) and Kiểm đếm
-- đàn (headcount) are gone: their plan items become the two, their work not started yet is removed, work done stays.

-- 1. A cow of work done cow by cow says how it went: Ổn (ok), its readings ticket, skipped (with why), or values.
-- Keep intermediate objects private to the migrator and remove them in this transaction.
CREATE SCHEMA sc_migration_v206;

ALTER TABLE work_task_targets
    ADD COLUMN ok BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN readings_task_id UUID,
    ADD COLUMN note VARCHAR(300),
    ADD CONSTRAINT fk_target_readings FOREIGN KEY (farm_id, readings_task_id) REFERENCES work_tasks(farm_id, id),
    ADD CONSTRAINT uq_target_readings UNIQUE (readings_task_id),
    ADD CONSTRAINT ck_target_outcome CHECK (
        (done_at IS NULL AND NOT ok AND readings_task_id IS NULL AND note IS NULL)
        OR (done_at IS NOT NULL AND (ok::int + (readings_task_id IS NOT NULL)::int + (skipped IS NOT NULL)::int
                                     + (results <> '[]'::jsonb)::int) = 1));

-- 2. Plan items. A measuring item: one of the old kinds, or (no kind named) one weighing, or named for a temperature,
-- a weighing, a skin scan or a count, a deworming apart.
CREATE FUNCTION sc_migration_v206.measuring(t jsonb) RETURNS boolean LANGUAGE sql IMMUTABLE AS $$
    SELECT coalesce(t->>'type', '') IN ('temp', 'weigh', 'skin', 'headcount')
        OR (t->>'type' IS NULL AND lower(t->>'title') !~ '(tẩy giun|ký sinh)'
            AND (t->>'kind' = 'WEIGH' OR lower(t->>'title') ~ '(nhiệt|cân|quét da|đếm)'))
$$;

-- A lot's plan: its measuring items go; Kiểm tra đàn every day at 16:30; Cập nhật thông số of the whole lot every 14 days
-- from day 15 and on its last day (day 1 has the intake's full check).
CREATE FUNCTION sc_migration_v206.lot_tasks(tasks jsonb, len int) RETURNS jsonb LANGUAGE sql AS $$
    SELECT coalesce(jsonb_agg(t) FILTER (WHERE NOT sc_migration_v206.measuring(t)), '[]'::jsonb)
        || CASE WHEN bool_or(t->>'type' = 'herdcheck') THEN '[]'::jsonb ELSE jsonb_build_array(jsonb_build_object(
               'kind', 'CARE', 'type', 'herdcheck', 'title', 'Kiểm tra đàn', 'time', '16:30', 'durationMinutes', 30,
               'fromDay', 1, 'toDay', len)) END
        || CASE WHEN bool_or(t->>'type' = 'readings') THEN '[]'::jsonb ELSE coalesce((
               SELECT jsonb_agg(jsonb_build_object('kind', 'WEIGH', 'type', 'readings', 'title', 'Cập nhật thông số',
                   'time', '08:00', 'durationMinutes', 60, 'fromDay', d, 'toDay', d) ORDER BY d)
               FROM (SELECT generate_series(15, len - 1, 14) AS d UNION SELECT len WHERE len >= 2) days), '[]'::jsonb) END
    FROM jsonb_array_elements(tasks) t
$$;

-- A treatment protocol: its measuring items are the cow's Cập nhật thông số, at the same days and time.
CREATE FUNCTION sc_migration_v206.cow_tasks(tasks jsonb) RETURNS jsonb LANGUAGE sql AS $$
    SELECT coalesce(jsonb_agg(CASE WHEN sc_migration_v206.measuring(t)
               THEN (t - 'evidence' - 'reviewLevel') || jsonb_build_object('type', 'readings', 'title', 'Cập nhật thông số')
               ELSE t END), '[]'::jsonb)
    FROM jsonb_array_elements(tasks) t
$$;

-- 3. Work not started yet that a measuring item gave, or of an old kind, is removed (before the plans change, while
-- their slots still name them); work done stays as it was.
CREATE TABLE sc_migration_v206.gone AS
    SELECT s.work_task_id AS id FROM work_task_specs s JOIN work_tasks w ON w.farm_id = s.farm_id AND w.id = s.work_task_id
    WHERE w.status = 'PLANNED' AND s.review_state = 'OPEN' AND (
        s.task_type IN ('temp', 'weigh', 'skin', 'headcount')
        OR EXISTS (SELECT 1 FROM production_batch_care_plans p, jsonb_array_elements(p.tasks) t
                   WHERE p.farm_id = s.farm_id AND p.production_batch_id = s.production_batch_id AND sc_migration_v206.measuring(t)
                     AND s.plan_slot = left(t->>'time', 5) || '|' || (t->>'title'))
        OR EXISTS (SELECT 1 FROM cattle_treatment_plans p, jsonb_array_elements(p.tasks) t
                   WHERE p.farm_id = s.farm_id AND p.case_id = s.case_id AND sc_migration_v206.measuring(t)
                     AND s.plan_slot = left(t->>'time', 5) || '|' || (t->>'title')));
-- Plan work handed out without its spec (a hand-out after a commit that lost it; fixed with this change): a task not
-- started, of a lot's plan by its title and time on a day of the plan, and no spec. The plan hands it out again.
INSERT INTO sc_migration_v206.gone
    SELECT w.id FROM work_tasks w
    WHERE w.status = 'PLANNED' AND w.started_at IS NULL AND w.source_type = 'STANDALONE'
      AND NOT EXISTS (SELECT 1 FROM work_task_specs s WHERE s.farm_id = w.farm_id AND s.work_task_id = w.id)
      AND EXISTS (SELECT 1 FROM production_batch_care_plans p JOIN production_batches b ON b.farm_id = p.farm_id
                      AND b.id = p.production_batch_id, jsonb_array_elements(p.tasks) t
                  WHERE p.farm_id = w.farm_id AND w.description LIKE b.name || ' · %' AND t->>'title' = w.title
                    AND left(t->>'time', 5) = to_char(w.scheduled_at, 'HH24:MI')
                    AND (w.scheduled_at::date - p.start_date + 1) BETWEEN (t->>'fromDay')::int AND (t->>'toDay')::int);

-- Work missed that already cost its points is the record of that: it stays.
DELETE FROM sc_migration_v206.gone g WHERE EXISTS (SELECT 1 FROM worker_points p WHERE p.work_task_id = g.id);

DELETE FROM notifications WHERE related_resource_id IN (SELECT id FROM sc_migration_v206.gone);
DELETE FROM sync_change_logs WHERE entity_id IN (SELECT id FROM sc_migration_v206.gone);
DELETE FROM operations_audit_logs WHERE source_id IN (SELECT id FROM sc_migration_v206.gone);
DELETE FROM vaccine_deferrals WHERE work_task_id IN (SELECT id FROM sc_migration_v206.gone);
UPDATE work_tasks SET time_slot_id = NULL, execution_round_id = NULL, planned_starts_at = NULL, planned_ends_at = NULL,
    timing_state = 'UNSCHEDULED' WHERE id IN (SELECT id FROM sc_migration_v206.gone);
DELETE FROM work_time_plan_history WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v206.gone));
DELETE FROM work_time_slots WHERE plan_id IN (SELECT id FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v206.gone));
DELETE FROM work_time_plans WHERE work_task_id IN (SELECT id FROM sc_migration_v206.gone);
DELETE FROM work_tasks WHERE id IN (SELECT id FROM sc_migration_v206.gone);

-- 4. The plans and templates as the two kinds say.
UPDATE care_templates SET tasks = sc_migration_v206.lot_tasks(tasks, length_days), updated_at = now() WHERE scope = 'LOT';
UPDATE care_templates SET tasks = sc_migration_v206.cow_tasks(tasks), updated_at = now()
    WHERE scope = 'CATTLE' AND EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE sc_migration_v206.measuring(t));
UPDATE production_batch_care_plans SET tasks = sc_migration_v206.lot_tasks(tasks, length_days);
UPDATE cattle_treatment_plans SET tasks = sc_migration_v206.cow_tasks(tasks)
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE sc_migration_v206.measuring(t));

-- 5. No new work of the old kinds (work done before keeps its kind, for the record).
ALTER TABLE work_task_specs ADD CONSTRAINT ck_spec_no_old_measuring
    CHECK (task_type NOT IN ('temp', 'weigh', 'skin', 'headcount')) NOT VALID;

-- The helpers were this migration's own (a migration run may share its session with the next).
DROP TABLE sc_migration_v206.gone;
DROP FUNCTION sc_migration_v206.lot_tasks(jsonb, int);
DROP FUNCTION sc_migration_v206.cow_tasks(jsonb);
DROP FUNCTION sc_migration_v206.measuring(jsonb);

DROP SCHEMA sc_migration_v206;
