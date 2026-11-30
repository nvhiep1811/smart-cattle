-- Sửa chữa (repair) is no kind of work of its own (design 2026-11-30): it is Việc khác (other), whose steps the owner
-- sets. Work handed out keeps the steps it was given; a plan or template item of the old kind with no steps of its own
-- takes the steps Sửa chữa had (the photo before, after, then the tick), so nothing it asked for is lost.
CREATE SCHEMA sc_migration_v236;

UPDATE work_task_specs SET task_type = 'other' WHERE task_type = 'repair';

CREATE FUNCTION sc_migration_v236.fold(tasks jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT coalesce(jsonb_agg(CASE WHEN t->>'type' = 'repair'
                                   THEN jsonb_set(
                                            CASE WHEN jsonb_typeof(t->'evidence') = 'array' AND jsonb_array_length(t->'evidence') > 0
                                                 THEN t
                                                 ELSE jsonb_set(t, '{evidence}', '[{"kind":"cam","label":"Ảnh trước, sau","optional":false},{"kind":"ok","label":"Đã thử, chạy bình thường","optional":false}]'::jsonb)
                                            END,
                                            '{type}', '"other"')
                                   ELSE t END ORDER BY n), '[]'::jsonb)
    FROM jsonb_array_elements(tasks) WITH ORDINALITY AS x(t, n)
$$;

UPDATE care_templates SET tasks = sc_migration_v236.fold(tasks), updated_at = now()
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'repair');
UPDATE production_batch_care_plans SET tasks = sc_migration_v236.fold(tasks)
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'repair');
UPDATE cattle_treatment_plans SET tasks = sc_migration_v236.fold(tasks)
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'repair');

DROP FUNCTION sc_migration_v236.fold(jsonb);
DROP SCHEMA sc_migration_v236;
