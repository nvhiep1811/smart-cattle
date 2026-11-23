package com.smartcattle.core_service.domain.sales.repository;

import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighTask;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The weighing task linked to a sale plan. */
@Repository
@RequiredArgsConstructor
public class SaleWeighRepository {
    private final JdbcTemplate jdbc;

    public Optional<WeighTask> of(UUID farm, UUID plan) {
        return jdbc.query("""
                SELECT p.id, t.id, t.status, t.assigned_membership_id, t.scheduled_at
                FROM sale_plans p JOIN work_tasks t ON t.farm_id = p.farm_id AND t.id = p.weigh_task_id
                WHERE p.farm_id = ? AND p.id = ?
                """, (r, n) -> new WeighTask(r.getObject(1, UUID.class), r.getObject(2, UUID.class), r.getString(3),
                r.getObject(4, UUID.class), r.getObject(5, LocalDateTime.class)), farm, plan).stream().findFirst();
    }

    /** The ticket's weighing not handed in yet (PLANNED or IN_PROGRESS, review open), with what a change needs. */
    public record OpenTask(UUID id, String status, long version, LocalDateTime scheduledAt, LocalDateTime dueAt) {}

    public Optional<OpenTask> open(UUID farm, UUID plan) {
        return jdbc.query("""
                SELECT t.id, t.status, t.version, t.scheduled_at, t.due_at
                FROM sale_plans p JOIN work_tasks t ON t.farm_id = p.farm_id AND t.id = p.weigh_task_id
                LEFT JOIN work_task_specs s ON s.farm_id = t.farm_id AND s.work_task_id = t.id
                WHERE p.farm_id = ? AND p.id = ? AND t.status IN ('PLANNED', 'IN_PROGRESS')
                  AND coalesce(s.review_state, 'OPEN') IN ('OPEN', 'RETURNED')
                """, (r, n) -> new OpenTask(r.getObject(1, UUID.class), r.getString(2), r.getLong(3),
                r.getObject(4, LocalDateTime.class), r.getObject(5, LocalDateTime.class)), farm, plan).stream().findFirst();
    }

    /** The ticket a run belongs to (its latest weighing), if the task is one. */
    public Optional<UUID> planOfTask(UUID farm, UUID task) {
        return jdbc.queryForList("SELECT id FROM sale_plans WHERE farm_id=? AND weigh_task_id=?", UUID.class, farm, task)
                .stream().findFirst();
    }

    /** Where the cows stand: their barns' names, in name order ("Chuồng A, Chuồng B"); empty when none has a barn. */
    public String barnsOf(UUID farm, List<UUID> cattle) {
        if (cattle.isEmpty()) return "";
        return String.join(", ", jdbc.queryForList("""
                SELECT DISTINCT b.name FROM cattle c JOIN barns b ON b.farm_id=c.farm_id AND b.id=c.barn_id
                WHERE c.farm_id=? AND c.id = ANY(?) ORDER BY b.name
                """, String.class, farm, cattle.toArray(UUID[]::new)));
    }

    /** A lot's cows still on the farm, by ear tag. */
    public List<java.util.Map.Entry<UUID, String>> lotCows(UUID farm, UUID lot) {
        return jdbc.query("""
                SELECT id, code FROM cattle WHERE farm_id=? AND production_batch_id=? AND status='ACTIVE' AND deleted_at IS NULL
                ORDER BY code
                """, (r, n) -> java.util.Map.entry(r.getObject(1, UUID.class), r.getString(2)), farm, lot);
    }

    /** Caller holds the farm lock. */
    public void link(UUID farm, UUID plan, UUID task) {
        jdbc.update("UPDATE sale_plans SET weigh_task_id = ?, updated_at = now() WHERE farm_id = ? AND id = ?", task, farm, plan);
    }
}
