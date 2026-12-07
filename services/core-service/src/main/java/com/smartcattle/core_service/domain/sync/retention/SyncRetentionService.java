package com.smartcattle.core_service.domain.sync.retention;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;

import java.util.UUID;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncRetentionService {
    private static final Duration LOG_RETENTION = Duration.ofDays(30);
    private final SyncRetentionRepository repository;
    private final SyncCursorRepository cursors;

    public record CleanupResult(boolean acquired, int logsDeleted, int cursorsDeleted, int snapshotsDeleted) {}

    /** Internal maintenance only; never called by an HTTP controller or under a user transaction. */
    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.READ_COMMITTED, timeout = 30)
    public CleanupResult cleanFarm(UUID farmId) {
        if (!repository.tryLockFarm(farmId)) return new CleanupResult(false, 0, 0, 0);
        var now = repository.databaseTime();
        int snapshotsDeleted = repository.deleteExpiredSnapshot(farmId, now);
        int cursorsDeleted = repository.deleteExpiredCursors(farmId, now);
        repository.deleteExpiredDeviceEvents(farmId, now.minus(LOG_RETENTION));
        var position = cursors.position(farmId);
        long upperBound = repository.protectedWatermark(farmId, now, position.watermark());
        long nextFloor = SyncRetentionPolicy.eligibleFloor(position.floor(), upperBound,
                now.minus(LOG_RETENTION), repository.candidates(farmId, position.floor(), upperBound));
        int logsDeleted = nextFloor > position.floor()
                ? repository.purgePrefix(farmId, position.floor(), nextFloor) : 0;
        return new CleanupResult(true, logsDeleted, cursorsDeleted, snapshotsDeleted);
    }
}
