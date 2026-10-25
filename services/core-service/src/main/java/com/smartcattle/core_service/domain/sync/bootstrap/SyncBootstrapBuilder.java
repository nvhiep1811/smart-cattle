package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorRepository;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncBootstrapDtos.Started;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader.Projection;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class SyncBootstrapBuilder {
    private final SyncCursorAccess access;
    private final SyncCursorRepository cursors;
    private final SyncSnapshotProjectionReader reader;
    private final SyncBootstrapRepository snapshots;
    private final SyncSnapshotLimits limits;
    private final JsonMapper json;

    @Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ, timeout = 30)
    public Started create(UUID farm, UUID device) {
        var binding = access.lock(farm, device);
        long watermark = cursors.position(farm).watermark();
        UUID snapshot = UUID.randomUUID();
        var expiresAt = snapshots.create(snapshot, binding, watermark);
        int count = 0; long bytes = 0;
        for (Projection projection : Projection.values()) {
            long available = reader.count(projection, binding);
            if (available > limits.maxItems() - count) throw new AppException(ErrorCode.SYNC_SNAPSHOT_TOO_LARGE);
            for (int offset = 0; offset < available; offset += 500) {
                var items = reader.read(projection, binding, offset, 500);
                for (var item : items) bytes += json.writeValueAsBytes(item.data()).length;
                if (bytes > limits.maxBytes()) throw new AppException(ErrorCode.SYNC_SNAPSHOT_TOO_LARGE);
                snapshots.insert(snapshot, count, items);
                count += items.size();
            }
        }
        snapshots.finish(snapshot, count, bytes);
        return new Started(snapshots.pageToken(snapshot, 0), expiresAt);
    }
}
