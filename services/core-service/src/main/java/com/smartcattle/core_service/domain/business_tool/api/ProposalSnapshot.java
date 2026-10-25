package com.smartcattle.core_service.domain.business_tool.api;

import java.time.Instant;
import java.util.UUID;

/** Immutable business state; possession does not authorize a decision or execution. */
public record ProposalSnapshot(UUID id, UUID conversationId, UUID farmId, UUID createdBy,
        String toolName, String targetKind, UUID targetId, BusinessActionCommand proposedChanges,
        String confirmationStatus, String executionStatus, Instant expiresAt, boolean expired,
        UUID resultResourceId, Instant executedAt, UUID auditReference, CattleActionPayloads.Basis executionBasis) {
    public ProposalSnapshot(UUID id, UUID conversationId, UUID farmId, UUID createdBy, String toolName,
            String targetKind, UUID targetId, BusinessActionCommand proposedChanges, String confirmationStatus,
            String executionStatus, Instant expiresAt, boolean expired, UUID resultResourceId,
            Instant executedAt, UUID auditReference) {
        this(id, conversationId, farmId, createdBy, toolName, targetKind, targetId, proposedChanges,
                confirmationStatus, executionStatus, expiresAt, expired, resultResourceId, executedAt, auditReference, null);
    }
}
