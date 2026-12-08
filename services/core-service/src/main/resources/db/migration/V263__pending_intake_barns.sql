-- A pending worker intake reserves its main barn and every barn on a recorded line.
CREATE VIEW pending_intake_barns AS
SELECT o.farm_id, o.barn_id
FROM intake_orders o
JOIN work_tasks w ON w.farm_id=o.farm_id AND w.id=o.work_task_id
JOIN work_task_specs s ON s.farm_id=o.farm_id AND s.work_task_id=o.work_task_id
WHERE w.status<>'CANCELLED' AND s.review_state<>'ACCEPTED' AND o.barn_id IS NOT NULL
UNION ALL
SELECT o.farm_id, l.barn_id
FROM intake_orders o
JOIN work_tasks w ON w.farm_id=o.farm_id AND w.id=o.work_task_id
JOIN work_task_specs s ON s.farm_id=o.farm_id AND s.work_task_id=o.work_task_id
JOIN intake_order_lines l ON l.farm_id=o.farm_id AND l.order_id=o.id
WHERE w.status<>'CANCELLED' AND s.review_state<>'ACCEPTED' AND l.barn_id IS NOT NULL;
