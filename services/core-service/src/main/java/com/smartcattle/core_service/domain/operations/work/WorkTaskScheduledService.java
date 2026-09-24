package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Scheduled background service for automated work task materialization.
 * Runs nightly to pre-generate work tasks for upcoming schedules.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkTaskScheduledService {
    private final JdbcTemplate jdbc;
    private final WorkTaskMaterializationService materializer;
    private final OperationsClock clock;

    /**
     * Nightly job to materialize work tasks for all active farms for today and tomorrow
     * in the configured business timezone.
     */
    @Scheduled(
            cron = "${app.scheduling.work-tasks-cron:0 0 1 * * ?}",
            zone = "${operations.business-zone:Asia/Ho_Chi_Minh}"
    )
    public void scheduleNightlyMaterialization() {
        log.info("Starting nightly work task auto-materialization");
        List<UUID> activeFarms = jdbc.queryForList("SELECT id FROM farms WHERE status = 'ACTIVE'", UUID.class);
        LocalDate today = clock.now().toLocalDate();
        LocalDate target = today.plusDays(1);

        int totalCreated = 0;
        for (UUID farmId : activeFarms) {
            try {
                totalCreated += materializer.materializeFarmWindow(farmId, today, target);
            } catch (Exception ex) {
                log.error("Failed to auto-materialize work tasks for farm {}: {}", farmId, ex.getMessage());
            }
        }
        log.info("Completed nightly work task auto-materialization; total tasks created: {}", totalCreated);
    }
}
