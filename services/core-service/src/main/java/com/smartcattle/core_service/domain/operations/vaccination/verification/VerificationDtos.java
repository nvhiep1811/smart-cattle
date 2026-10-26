package com.smartcattle.core_service.domain.operations.vaccination.verification;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class VerificationDtos {
    private VerificationDtos() {}
    public enum SessionStatus {DRAFT, OPEN, SUBMITTED, UNDER_REVIEW, ACCEPTED, DISPUTED, CANCELLED}
    public enum VerificationStatus {LEGACY_UNVERIFIED, NOT_REQUIRED, PENDING_REVIEW, VERIFIED, DISPUTED}
    public enum EvidenceMode {BASIC, PHOTO, DUAL_CONFIRMATION}
    public enum Unit {ML, DOSE}
    public enum MovementKind {ISSUE, RETURN_USABLE, DISCARD, WASTE, COMPENSATION}
    public enum ReviewOutcome {CONFIRMED, INCONCLUSIVE, DISPUTED}
    public enum ResolutionKind {ACCEPT, DISPUTE, CANCEL}
    public record DesignateReviewer(@NotNull UUID membershipId,@Positive long expectedVersion,@NotBlank @Size(max=2000) String reason) {}
    public record Review(@NotNull UUID recordId,@NotNull ReviewOutcome outcome,@NotNull LocalDateTime observedAt,
            @NotBlank @Size(max=100) String method,@NotBlank @Size(max=2000) String note,@Positive long expectedVersion) {}
    public record Resolve(@Positive long expectedVersion,@NotNull ResolutionKind kind,@NotBlank @Size(max=2000) String reason) {}
    public record Amendment(@Positive long expectedVersion,@NotBlank @Size(max=2000) String reason,
            @NotNull @Size(max=50) List<@NotNull UUID> lateRecordIds,
            @NotNull @Size(max=50) List<@NotNull @Valid Allocate> allocationChanges,
            @NotNull @Size(max=50) List<@NotNull UUID> extendedReviewRecordIds,
            @Size(max=50) List<@NotNull @Valid Movement> movementChanges) {}
    public record ReviewView(UUID id,UUID recordId,long cohortVersion,long sessionVersion,UUID reviewerId,
            ReviewOutcome outcome,LocalDateTime observedAt,String method,String note,Instant recordedAt) {}
    public record CohortRecordView(UUID recordId,UUID cattleId,UUID performerId,boolean reviewRequired,boolean sampled,
            long reviewInputVersion,ReviewOutcome outcome) {}
    public record ReviewerView(UUID membershipId,UUID userId,UUID designatedBy,Instant designatedAt,boolean active) {}
    public record Policy(@NotNull EvidenceMode mode, @Min(1) @Max(100) int samplePercent) {}
    public record CreateSession(UUID scheduleId, UUID assignedMembershipId,
            @NotBlank @Size(max=100) String productCode, @NotBlank @Size(max=150) String vaccineName,
            @NotBlank @Size(max=500) String doseDefinition, @Valid Policy policy) {}
    public record OpenSession(@Positive long expectedVersion) {}
    public record Submit(@Positive long expectedVersion) {}
    public record SampleView(UUID id, UUID recordId, UUID cattleId) {}
    public record SessionView(UUID id, UUID farmId, UUID scheduleId, UUID assignedMembershipId,
            String productCode, String vaccineName, String doseDefinition, Policy policy, SessionStatus status,
            long version, UUID createdBy, Instant createdAt, Instant updatedAt, Instant openedAt) {}
    public record RecordVerification(UUID recordId, UUID sessionId, VerificationStatus status) {}
    public record CreateLot(@NotBlank @Size(max=100) String productCode,
            @NotBlank @Size(max=100) String lotNumber, @NotNull LocalDate expiryDate, @NotNull Unit unit,
            @NotBlank @Size(max=500) String labelDoseReference, LocalDateTime openedAt, LocalDateTime mixedAt) {}
    public record LotView(UUID id, UUID farmId, String productCode, String lotNumber, LocalDate expiryDate,
            Unit unit, String labelDoseReference, LocalDateTime openedAt, LocalDateTime mixedAt) {}
    public record Movement(@NotNull UUID lotId, @NotNull MovementKind kind,
            @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=12,fraction=6) BigDecimal quantity,
            @NotNull LocalDateTime occurredAt, @Size(max=2000) String reason, UUID compensatesId,
            @Positive long expectedVersion) {}
    public record MovementView(UUID id, UUID lotId, MovementKind kind, BigDecimal quantity,
            LocalDateTime occurredAt, String reason, UUID compensatesId, UUID actorId,
            long sessionVersion, Instant recordedAt, boolean confirmed) {}
    public record Allocation(@NotNull UUID lotId,
            @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=12,fraction=6) BigDecimal quantity) {}
    public record Allocate(@NotNull UUID recordId, @NotNull @Size(max=50) List<@Valid Allocation> allocations,
            @Positive long expectedVersion, @Size(max=2000) String reason) {}
    public record ConfirmMovement(@Positive long expectedVersion, @NotBlank @Size(max=2000) String reason) {}
    public record ReconciliationLine(UUID lotId, Unit unit, BigDecimal issued, BigDecimal used,
            BigDecimal returned, BigDecimal discarded, BigDecimal waste, BigDecimal difference) {}
}
