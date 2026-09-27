package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

public final class AgentActionProposalDtos {
    private AgentActionProposalDtos() { }

    public record CreateRequest(UUID barnId, UUID cattleId, String taskContent,
                                LocalDateTime scheduledAt, Priority priority, UUID assignedMembershipId) { }
    public record TargetResource(String kind, UUID id) { }
    public record ExecutionResult(String resourceType, UUID resourceId, Instant executedAt) { }
    public record ProposalResponse(UUID proposalId, UUID conversationId, UUID farmId, String toolName,
                                   TargetResource targetResource, CreateRequest proposedChanges,
                                   String confirmationStatus, String executionStatus, Instant expiresAt,
                                   UUID auditReference, ExecutionResult executionResult) { }
}
