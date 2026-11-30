package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.work.PlanDayOf;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The plan day a task was handed out for, from its spec's link to a lot's or a case's plan. */
@Repository
@RequiredArgsConstructor
class PlanDayRepository implements PlanDayOf {
    private final JdbcTemplate jdbc;

    @Override
    public Optional<LocalDate> planDay(UUID farm, UUID task) {
        return jdbc.query("""
                SELECT plan_date FROM work_task_specs
                WHERE farm_id=? AND work_task_id=? AND plan_date IS NOT NULL AND (production_batch_id IS NOT NULL OR case_id IS NOT NULL)
                """, (r, n) -> r.getObject(1, LocalDate.class), farm, task).stream().findFirst();
    }
}
