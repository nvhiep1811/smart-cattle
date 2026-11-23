package com.smartcattle.core_service.domain.sync.journal;

import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Internal projection event, never a client-controlled request DTO. */
public record SyncChange(UUID farmId, EntityType entityType, UUID entityId,
        Operation operation, JsonNode payload, UUID deviceId, UUID changedBy) {
    public enum EntityType {
        CATTLE, BARN, PRODUCTION_BATCH, FEED_TYPE, FEEDING_SCHEDULE, DAILY_FEED_LOG,
        CARE_SCHEDULE, CARE_RECORD, VACCINATION_SCHEDULE, VACCINATION_TARGET,
        VACCINATION_RECORD, GROWTH_RECORD, WORK_TASK
    }
    public enum Operation { UPSERT, DELETE }
}
