package com.smartcattle.core_service.domain.fieldrequest.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public final class FieldRequestDtos {
    private FieldRequestDtos() { }

    public enum Type { CATTLE_MOVE, ISOLATION, SUPPLY }
    public enum Status { PENDING, ASSIGNED, COMPLETED, REJECTED, CANCELLED }
    public enum Urgency { NORMAL, HIGH, URGENT }
    public enum Decision { ASSIGN_TASK, RECORD, ORDER, REJECT, CANCEL }

    public record CreateRequest(Type type, List<UUID> cattleIds, UUID toBarnId, String reason, Urgency urgency,
                                LocalDateTime alreadyMovedAt, String supplyName, BigDecimal supplyQuantity,
                                String supplyUnit) { }
    public record AssignRequest(Long expectedVersion, UUID assignedMembershipId, LocalDateTime scheduledAt,
                                LocalDateTime busyUntil, LocalDateTime dueAt, Priority priority, String note) { }
    public record RecordRequest(Long expectedVersion, LocalDateTime movedAt) { }
    public record NoteRequest(Long expectedVersion, String note) { }
    public record RejectRequest(Long expectedVersion, String reason) { }
    public record CloseRequest(Long expectedVersion, String reason) { }
    public record VersionRequest(Long expectedVersion) { }

    public record CattleRef(UUID cattleId, String code, UUID fromBarnId, String fromBarnName) { }
    public record FieldRequestView(UUID id, UUID farmId, Type type, Status status, Urgency urgency, String reason,
                                   UUID requestedBy, UUID requesterMembershipId, String requesterName,
                                   List<CattleRef> cattle, UUID toBarnId, String toBarnName, LocalDateTime alreadyMovedAt,
                                   String supplyName, BigDecimal supplyQuantity, String supplyUnit,
                                   Decision decision, String decisionNote, UUID decidedBy, Instant decidedAt,
                                   UUID workTaskId, LocalDateTime recordedMovedAt,
                                   Instant createdAt, Instant updatedAt, long version,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) String closeReason,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) UUID closedBy,
                                   @JsonInclude(JsonInclude.Include.NON_NULL) Instant closedAt) {
        public FieldRequestView(UUID id, UUID farmId, Type type, Status status, Urgency urgency, String reason,
                                UUID requestedBy, UUID requesterMembershipId, String requesterName,
                                List<CattleRef> cattle, UUID toBarnId, String toBarnName, LocalDateTime alreadyMovedAt,
                                String supplyName, BigDecimal supplyQuantity, String supplyUnit,
                                Decision decision, String decisionNote, UUID decidedBy, Instant decidedAt,
                                UUID workTaskId, LocalDateTime recordedMovedAt,
                                Instant createdAt, Instant updatedAt, long version) {
            this(id, farmId, type, status, urgency, reason, requestedBy, requesterMembershipId, requesterName,
                    cattle, toBarnId, toBarnName, alreadyMovedAt, supplyName, supplyQuantity, supplyUnit,
                    decision, decisionNote, decidedBy, decidedAt, workTaskId, recordedMovedAt,
                    createdAt, updatedAt, version, null, null, null);
        }
    }
    public record Filter(Status status, Type type, boolean mine) { }
}
