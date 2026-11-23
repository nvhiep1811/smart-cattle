-- As V210, one level down: creating a work task is one command too (a plan item's hand-out creates it under the key
-- "care-plan:<hand-out key>", an intake under "intake:…"). Where the task was deleted since, a retry replayed a task id
-- that no longer exists and the hand-out then failed on it. Receipts of task creations whose task is gone go.
DELETE FROM cattle_command_receipts r
WHERE r.method = 'POST' AND r.route = '/work-tasks'
  AND r.response ->> 'id' IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM work_tasks w WHERE w.farm_id = r.farm_id AND w.id = (r.response ->> 'id')::uuid);
