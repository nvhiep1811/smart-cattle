package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.domain.operations.acceptance.TaskPhase.Facts;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The facts a task's phase is worked out from, for many tasks in one read (spec 2026-11-29-trang-thai-viec-design). */
@Repository
@RequiredArgsConstructor
class TaskPhaseRepository {
    private final JdbcTemplate jdbc;

    /** A task's facts, and who may see it (its assignee, and those it is shared with). */
    record Row(UUID task, UUID assignee, List<UUID> helpers, Facts facts) { }

    List<Row> rows(UUID farm, List<UUID> tasks) {
        if (tasks.isEmpty()) return List.of();
        var args = new ArrayList<Object>(List.of(farm));
        args.addAll(tasks);
        return jdbc.query("""
                SELECT t.id, t.assigned_membership_id, s.helper_membership_ids, t.status, s.review_state, s.blocked_at IS NOT NULL,
                       COALESCE(t.planned_starts_at, t.scheduled_at), COALESCE(s.redo_due_at, t.due_at), t.started_at,
                       COALESCE(s.done_at, s.handed_in_at, t.completed_at), s.late_excused_at IS NOT NULL,
                       EXISTS (SELECT 1 FROM worker_points p WHERE p.work_task_id=t.id AND p.kind IN ('LATE_URGENT','LATE_NORMAL'))
                FROM work_tasks t LEFT JOIN work_task_specs s ON s.farm_id=t.farm_id AND s.work_task_id=t.id
                WHERE t.farm_id=? AND t.id IN (%s)
                """.formatted(String.join(",", tasks.stream().map(x -> "?").toList())), (r, n) -> {
            var helpers = r.getArray(3);
            return new Row(r.getObject(1, UUID.class), r.getObject(2, UUID.class),
                    helpers == null ? List.of() : List.of((UUID[]) helpers.getArray()),
                    new Facts(r.getString(4), r.getString(5), r.getBoolean(6), r.getObject(7, LocalDateTime.class),
                            r.getObject(8, LocalDateTime.class), r.getObject(9, LocalDateTime.class),
                            r.getObject(10, LocalDateTime.class), r.getBoolean(12), r.getBoolean(11)));
        }, args.toArray());
    }
}
