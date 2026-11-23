package com.smartcattle.core_service.domain.operations.health;

import java.time.LocalDateTime;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Drugs given by handed-in work, cow by cow, for the sale's withdrawal check. A vaccine or deworming is handed in once for
 * all its cows, so each cow's dose is dated at the hand-in. The cows: those listed on the work and not skipped (a list
 * all skipped gives no dose), else, with no list, the lot's cows now less the ones kept for a catch-up shot. The drug: the catch-up's own, else the one named on the work,
 * else the lot plan item's of that day; none named leaves it unknown, which blocks the sale.
 */
@Repository
@RequiredArgsConstructor
public class MedicationDoseRepository {
    /** Work whose hand-in means its cows were given a drug (a Tiêm bù is a vacc too). */
    public static final Set<String> DOSED = Set.of("vacc", "deworm");

    private final JdbcTemplate jdbc;

    /** Records the work's doses once; a second hand-in (after a return) keeps the first time given. */
    public int recordHandIn(UUID farm, UUID task, String taskType, UUID actor, LocalDateTime at) {
        String source = "deworm".equals(taskType) ? "DEWORM" : "VACCINE";
        return jdbc.update("""
                WITH listed AS (
                    -- Every cow on the work's list, skipped or not: a list, even all skipped, is never the whole lot.
                    SELECT t.cattle_id, t.skipped FROM work_task_targets t
                    WHERE t.farm_id = ? AND t.work_task_id = ?),
                lot AS (
                    SELECT c.id AS cattle_id FROM work_task_specs s
                    JOIN cattle c ON c.farm_id = s.farm_id AND c.production_batch_id = s.production_batch_id
                    WHERE s.farm_id = ? AND s.work_task_id = ? AND c.status = 'ACTIVE' AND c.deleted_at IS NULL
                      AND NOT EXISTS (SELECT 1 FROM vaccine_deferrals d
                          WHERE d.farm_id = s.farm_id AND d.cattle_id = c.id AND d.production_batch_id = s.production_batch_id
                            AND d.missed_on = s.plan_date AND d.slot = s.plan_slot)),
                cows AS (
                    SELECT cattle_id FROM listed WHERE skipped IS NULL
                    UNION SELECT cattle_id FROM lot WHERE NOT EXISTS (SELECT 1 FROM listed)),
                drug AS (
                    -- The plan item of that slot on that day of the lot's plan (two phases may share a time and title).
                    SELECT med FROM (
                        SELECT s.medication_id AS med, 1 AS rank FROM work_task_specs s
                        WHERE s.farm_id = ? AND s.work_task_id = ? AND s.medication_id IS NOT NULL
                        UNION ALL
                        SELECT NULLIF(item->>'medicationId', '')::uuid, 2 FROM work_task_specs s
                        JOIN production_batch_care_plans p ON p.farm_id = s.farm_id AND p.production_batch_id = s.production_batch_id
                        CROSS JOIN LATERAL jsonb_array_elements(p.tasks) item
                        WHERE s.farm_id = ? AND s.work_task_id = ? AND s.plan_slot = left(item->>'time', 5) || '|' || (item->>'title')
                          AND (s.plan_date - p.start_date + 1) BETWEEN (item->>'fromDay')::int AND (item->>'toDay')::int
                    ) named ORDER BY (med IS NULL), rank LIMIT 1)
                INSERT INTO medication_doses(id, farm_id, cattle_id, work_task_id, source, medication_id, medication_name,
                    withdrawal_period_days, given_at, created_by)
                SELECT gen_random_uuid(), ?, cows.cattle_id, ?, CASE WHEN cu.id IS NOT NULL THEN 'CATCH_UP' ELSE ? END,
                    m.id, COALESCE(m.name, left(w.title, 150)), m.withdrawal_period_days, ?, ?
                FROM cows
                JOIN work_tasks w ON w.farm_id = ? AND w.id = ?
                LEFT JOIN vaccine_deferrals cu ON cu.farm_id = ? AND cu.work_task_id = ? AND cu.cattle_id = cows.cattle_id
                LEFT JOIN drug ON true
                LEFT JOIN medications m ON m.farm_id = ? AND m.id = COALESCE(cu.medication_id, drug.med)
                ON CONFLICT (farm_id, work_task_id, cattle_id) DO NOTHING
                """,
                farm, task, farm, task, farm, task, farm, task,
                farm, task, source, at, actor,
                farm, task, farm, task, farm);
    }
}
