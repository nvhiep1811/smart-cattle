package com.smartcattle.core_service.domain.sales.repository;

import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighTask;
import java.time.LocalDateTime;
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

    /** Caller holds the farm lock. */
    public void link(UUID farm, UUID plan, UUID task) {
        jdbc.update("UPDATE sale_plans SET weigh_task_id = ?, updated_at = now() WHERE farm_id = ? AND id = ?", task, farm, plan);
    }
}
