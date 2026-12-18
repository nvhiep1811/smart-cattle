package com.smartcattle.core_service.domain.business_tool.api;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.work.WorkDurationDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

public final class BusinessActionPayloads {
    private BusinessActionPayloads() { }

    public record CreateRequest(UUID barnId, UUID cattleId, String taskContent,
                                LocalDateTime scheduledAt, Priority priority, UUID assignedMembershipId,
                                @JsonInclude(JsonInclude.Include.NON_NULL)
                                @JsonDeserialize(using = WorkDurationDeserializer.class) Integer durationMinutes) {
        public CreateRequest(UUID barnId, UUID cattleId, String taskContent, LocalDateTime scheduledAt,
                             Priority priority, UUID assignedMembershipId) {
            this(barnId, cattleId, taskContent, scheduledAt, priority, assignedMembershipId, null);
        }
    }
    public record TargetResource(String kind, UUID id) { }
    public record ExecutionResult(String resourceType, UUID resourceId, Instant executedAt) { }
    public record ProposalResponse(UUID proposalId, UUID conversationId, UUID farmId, String toolName,
                                   TargetResource targetResource, Object proposedChanges,
                                   String confirmationStatus, String executionStatus, Instant expiresAt,
                                   UUID auditReference, ExecutionResult executionResult,
                                   @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean superseded) { }
}
