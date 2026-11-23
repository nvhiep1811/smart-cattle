-- Tắm, chải, cắt móng (groom) is two kinds of work, each cow photographed (design 2026-11-15): Tắm (bath) and Cắt móng
-- (hoof). Work and plan items of the old kind take the one their title names; a title naming neither is a bath.
-- Keep intermediate objects private to the migrator and remove them in this transaction.
CREATE SCHEMA sc_migration_v209;

UPDATE work_task_specs s
SET task_type = CASE WHEN w.title ILIKE '%móng%' THEN 'hoof' ELSE 'bath' END
FROM work_tasks w
WHERE w.farm_id = s.farm_id AND w.id = s.work_task_id AND s.task_type = 'groom';

CREATE FUNCTION sc_migration_v209.split_groom(tasks jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE AS $$
    SELECT coalesce(jsonb_agg(CASE WHEN t->>'type' = 'groom'
                                   THEN jsonb_set(t, '{type}', to_jsonb(CASE WHEN t->>'title' ILIKE '%móng%' THEN 'hoof' ELSE 'bath' END))
                                   ELSE t END ORDER BY n), '[]'::jsonb)
    FROM jsonb_array_elements(tasks) WITH ORDINALITY AS x(t, n)
$$;

UPDATE care_templates SET tasks = sc_migration_v209.split_groom(tasks), updated_at = now()
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'groom');
UPDATE production_batch_care_plans SET tasks = sc_migration_v209.split_groom(tasks)
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'groom');
UPDATE cattle_treatment_plans SET tasks = sc_migration_v209.split_groom(tasks)
    WHERE EXISTS (SELECT 1 FROM jsonb_array_elements(tasks) t WHERE t->>'type' = 'groom');

DROP FUNCTION sc_migration_v209.split_groom(jsonb);

DROP SCHEMA sc_migration_v209;
