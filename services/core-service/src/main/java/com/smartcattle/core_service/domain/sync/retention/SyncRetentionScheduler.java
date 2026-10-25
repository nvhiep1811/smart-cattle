package com.smartcattle.core_service.domain.sync.retention;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.sync.retention.enabled", havingValue = "true", matchIfMissing = true)
public class SyncRetentionScheduler {
    private final SyncRetentionRepository repository;
    private final SyncRetentionService service;
    private UUID after;

    @Scheduled(fixedDelayString = "${app.sync.retention.scan-delay:PT5M}",
            initialDelayString = "${app.sync.retention.scan-delay:PT5M}")
    public synchronized void scan() {
        var farms = repository.farmsAfter(after);
        if (farms.isEmpty()) {
            after = null;
            return;
        }
        for (UUID farm : farms) {
            try {
                var result = service.cleanFarm(farm);
                if (result.logsDeleted() + result.cursorsDeleted() + result.snapshotsDeleted() > 0) {
                    log.info("Sync retention farm {}: logs={}, cursors={}, snapshots={}", farm,
                            result.logsDeleted(), result.cursorsDeleted(), result.snapshotsDeleted());
                }
            } catch (Exception ex) {
                log.error("Sync retention failed for farm {}", farm, ex);
            }
            after = farm;
        }
    }
}
