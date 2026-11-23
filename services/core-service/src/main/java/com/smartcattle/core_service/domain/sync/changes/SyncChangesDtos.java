package com.smartcattle.core_service.domain.sync.changes;

import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.Operation;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class SyncChangesDtos {
    private SyncChangesDtos() { }
    public record Item(long sequence, EntityType entityType, UUID entityId, Operation operation,
            Instant changedAt, JsonNode data) { }
    public record Page(List<Item> items, String nextCursor, boolean hasMore) { }
}
