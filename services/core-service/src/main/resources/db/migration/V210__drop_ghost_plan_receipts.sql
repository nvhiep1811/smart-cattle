-- A plan item's hand-out is one command keyed by its lot, day, slot and person, so a retry replays it. Unstarted work
-- deleted by V206–V208 (and by dev clean-ups) left its hand-out receipt behind: handing the same item out again then
-- replayed a task that no longer exists and gave nothing. Receipts of hand-outs whose task is gone go.
DELETE FROM cattle_command_receipts r
WHERE r.route = '/care-plans/day/assign'
  AND r.response ->> 'workTaskId' IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM work_tasks w WHERE w.farm_id = r.farm_id AND w.id = (r.response ->> 'workTaskId')::uuid);
