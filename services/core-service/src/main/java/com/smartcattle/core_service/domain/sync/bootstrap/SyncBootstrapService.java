package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorService;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Page;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Started;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionTimedOutException;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SyncBootstrapService {
    private final SyncBootstrapBuilder builder;
    private final SyncCursorAccess access;
    private final SyncBootstrapRepository snapshots;
    private final SyncCursorRepository positions;
    private final SyncCursorService cursors;

    public Started start(UUID farm, UUID device) {
        try { return builder.create(farm, device); }
        catch (PessimisticLockingFailureException ex) {
            throw new AppException(ErrorCode.CONFLICT, "Snapshot creation conflicted; retry bootstrap");
        } catch (TransactionTimedOutException | QueryTimeoutException ex) {
            throw new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Snapshot creation timed out");
        }
    }

    @Transactional
    public Page page(UUID farm, UUID device, String token, int limit) {
        if (limit < 1 || limit > 200) throw new AppException(ErrorCode.INVALID_INPUT);
        var binding = access.lock(farm, device);
        var stored = snapshots.find(token, binding);
        if (stored.scopeVersion() != binding.scopeVersion() || !stored.farmRole().equals(binding.farmRole())) {
            throw new AppException(ErrorCode.SYNC_SCOPE_CHANGED);
        }
        if (stored.expired() || stored.protocolVersion() != 1 || stored.watermark() < positions.position(farm).floor()) {
            throw new AppException(ErrorCode.SYNC_BOOTSTRAP_REQUIRED);
        }
        var items = snapshots.items(stored.snapshotId(), stored.afterOrdinal(), limit);
        int lastOrdinal = stored.afterOrdinal() + items.size();
        boolean hasMore = lastOrdinal < stored.count();
        String next = hasMore ? snapshots.pageToken(stored.snapshotId(), lastOrdinal) : null;
        String changes = hasMore ? null : cursors.issue(farm, device, stored.watermark()).cursor();
        return new Page(items, stored.count(), hasMore, next, changes);
    }
}
