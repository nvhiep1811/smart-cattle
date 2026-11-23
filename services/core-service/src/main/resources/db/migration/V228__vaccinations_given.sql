-- Tiêm phòng: every shot a cow was given, in one place for the cow's profile, the barn's health index and the Agent.
-- Three sources:
--   RECORD — a vaccination record written directly (old flow, Agent proposals);
--   TASK   — a Tiêm phòng / Tiêm bù task the owner accepted, its vaccine the drug on the task (medication_doses);
--   TASK   — an accepted vaccination task handed in before doses were recorded (V225): named by its title.
CREATE VIEW vaccinations_given AS
SELECT r.farm_id, r.cattle_id, r.vaccine_name, r.vaccinated_at, r.dosage, 'RECORD'::varchar(10) AS source,
       r.id AS source_id, NULL::uuid AS work_task_id
FROM vaccination_records r
WHERE r.record_status = 'ACTIVE'
UNION ALL
SELECT d.farm_id, d.cattle_id, d.medication_name, d.given_at, NULL, 'TASK', d.id, d.work_task_id
FROM medication_doses d
JOIN work_task_specs s ON s.farm_id = d.farm_id AND s.work_task_id = d.work_task_id
WHERE d.source IN ('VACCINE', 'CATCH_UP') AND s.review_state = 'ACCEPTED'
UNION ALL
SELECT g.farm_id, g.cattle_id, t.title, coalesce(g.done_at, s.handed_in_at), NULL, 'TASK', t.id, t.id
FROM work_task_targets g
JOIN work_tasks t ON t.farm_id = g.farm_id AND t.id = g.work_task_id
JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id
WHERE s.task_type = 'vacc' AND s.review_state = 'ACCEPTED' AND g.skipped IS NULL
  AND NOT EXISTS (SELECT 1 FROM medication_doses d WHERE d.farm_id = g.farm_id AND d.work_task_id = g.work_task_id);
