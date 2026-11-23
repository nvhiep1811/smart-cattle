package com.smartcattle.core_service.domain.sync.bootstrap;

import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class SyncBootstrapDtos {
    private SyncBootstrapDtos() { }
    public record Request(@NotNull UUID deviceId) { }
    public record Started(String snapshotCursor, Instant expiresAt) { }
    public record Item(EntityType entityType, UUID entityId, JsonNode data) { }
    public record Page(List<Item> items, int totalItems, boolean hasMore, String nextPageCursor, String changesCursor) { }
}
