package com.smartcattle.core_service.domain.farm.api;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Consumer-owned read port so domain.farm reads worker sync history without depending on domain.sync. */
public interface WorkerSyncHistoryAccess {
    record SyncEvent(
            UUID id,
            UUID deviceId,
            String eventKind,
            String platform,
            String appVersion,
            int itemsSent,
            Instant occurredAt) { }

    List<SyncEvent> recentEvents(UUID farmId, UUID membershipId, int limit);
}
