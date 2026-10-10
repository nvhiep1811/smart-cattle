package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;

/**
 * Transactional application service for idempotent work-task materialization.
 * Kept separate from the scheduler so Spring can apply the transaction proxy
 * when the scheduled job invokes this operation.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkTaskMaterializationService {
    private final JdbcTemplate jdbc;
    private final MaterializeRepository repo;
    private final OperationsRepository operations;
    private final WorkNotificationRepository notifications;
    private final OperationsChangePublisher sync;
    private final WorkTimeService times;

    @Transactional
    public int materializeFarmWindow(UUID farmId, LocalDate from, LocalDate to) {
        // Same row and lock order as CattleCommandGuard: farm before schedules/tasks.
        // Read sources only after any concurrent schedule command has committed.
        var farms = jdbc.query("SELECT status FROM farms WHERE id=? FOR UPDATE",
                (rs, rowNum) -> rs.getString("status"), farmId);
        if (farms.isEmpty() || !"ACTIVE".equals(farms.getFirst())) return 0;
        UUID actor = jdbc.query("SELECT user_id FROM farm_memberships WHERE farm_id=? AND farm_role='FARM_OWNER' AND status='ACTIVE' LIMIT 1",
                (rs, rowNum) -> rs.getObject("user_id", UUID.class), farmId).stream().findFirst().orElse(null);
        if (actor == null) {
            log.warn("Skipping auto-materialization for farm {} - no active owner found", farmId);
            return 0;
        }

        int created = 0;
        int sourceCount = 0;
        MaterializeRepository.Source after = null;
        while (true) {
            var sources = repo.schedulerSourcesPage(farmId, from, to, after);
            if (sources.isEmpty()) break;
            sourceCount += sources.size();
            for (var source : sources) {
                for (var date = source.first(); !date.isAfter(source.last()); date = date.plusDays(1)) {
                    if(repo.eligibleAssignee(farmId,source,date)==null)continue;
                    UUID task = repo.insertMissing(farmId, source, date.atTime(source.time()), actor);
                    if (task != null) {
                        created++;
                        times.initializeOccurrence(farmId,task,actor);
                        operations.audit(farmId, actor, "CREATE", WORK_TASK, task, "Nightly auto-materialized task");
                        notifications.assigned(farmId, task);
                        sync.workTask(actor, operations.get(WORK_TASK, farmId, task, WorkService.WorkTask.class));
                    }
                    UUID existing=task==null?repo.existingTask(farmId,source,date.atTime(source.time())):task;
                    if(existing!=null)times.reconcileOccurrence(farmId,existing,actor);
                }
            }
            after = sources.getLast();
        }
        if (created > 0) {
            repo.auditCommand(farmId, actor, sourceCount, 0, created);
            log.info("Auto-materialized {} tasks for farm {}", created, farmId);
        }
        return created;
    }
}
