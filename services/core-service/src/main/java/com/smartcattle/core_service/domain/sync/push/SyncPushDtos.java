package com.smartcattle.core_service.domain.sync.push;

import java.util.List;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public final class SyncPushDtos {
    private SyncPushDtos() { }
    public enum Type {
        GROWTH_RECORD_CREATE, FEED_LOG_CREATE, CARE_RECORD_CREATE, VACCINATION_RECORD_CREATE,
        WORK_TASK_START, WORK_TASK_PROGRESS, WORK_TASK_COMPLETE
    }
    public record Operation(UUID operationId, Type type, UUID entityId, JsonNode payload) { }
    public record Request(UUID deviceId, List<Operation> operations) { }
    public record Prepared(UUID operationId, Type type, UUID entityId, Object payload, String hash) { }
    public record Result(UUID operationId, String status, UUID resourceId, String code, String message) { }
    public record Response(List<Result> results) { }
}
