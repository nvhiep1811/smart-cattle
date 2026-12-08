package com.smartcattle.core_service.domain.cattle.dto;

import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import java.util.UUID;
import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Explicit request/response contracts; no entity binding or exposure. */
public final class CattleDtos {
    private CattleDtos() { }
    public enum Sex { MALE, FEMALE }
    public enum Status { ACTIVE, SOLD, EXITED }
    public enum HistoryType { INTAKE, MOVEMENT, GROWTH }
    public record CreateCattleRequest(
            @NotBlank @Size(max=80) String code, @NotBlank @Size(max=100) String breed, @NotNull Sex sex,
            @PastOrPresent LocalDate birthDate, @Min(0) Integer estimatedAgeMonths,
            @NotBlank @Size(max=200) String source, @NotNull @PastOrPresent LocalDate entryDate,
            @NotNull @DecimalMin("0") @Digits(integer=17,fraction=2) BigDecimal purchasePrice,
            @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=9,fraction=3) BigDecimal initialWeightKg,
            @NotBlank @Size(max=100) String initialHealthStatus, UUID barnId, UUID productionBatchId,
            @Size(max=1000) String note) { }
    public record UpdateCattleRequest(@Size(min=1,max=80) String code, @Size(min=1,max=100) String breed, Sex sex,
            @PastOrPresent LocalDate birthDate, @Min(0) Integer estimatedAgeMonths,
            UUID productionBatchId, @Size(max=1000) String note) {
        @JsonAnySetter
        public void rejectUnknownField(String field, Object value) {
            throw new IllegalArgumentException("Unsupported cattle profile field: " + field);
        }
    }
    /** slotNo: a free slot of a tie-stall or pen barn (omitted = lowest free); group housing takes none. */
    public record MovementRequest(@NotNull UUID toBarnId, @NotNull @PastOrPresent LocalDateTime movedAt,
            @NotBlank @Size(max=1000) String reason, @JsonInclude(JsonInclude.Include.NON_NULL) @Min(1) Integer slotNo) {
        public MovementRequest(UUID toBarnId, LocalDateTime movedAt, String reason) { this(toBarnId,movedAt,reason,null); }
    }
    public record GroupMovementRequest(@NotEmpty List<@NotNull UUID> cattleIds, @NotNull UUID toBarnId,
            @NotNull @PastOrPresent LocalDateTime movedAt, @Size(max=1000) String reason) { }
    public record GrowthRequest(@NotNull @PastOrPresent LocalDateTime measuredAt,
            @NotNull @DecimalMin(value="0",inclusive=false) @Digits(integer=9,fraction=3) BigDecimal weightKg,
            @Size(max=1000) String note) { }
    public record CattleResponse(UUID id, UUID farmId, String code, String breed, Sex sex, LocalDate birthDate,
            Integer estimatedAgeMonths, Status status, UUID barnId, UUID productionBatchId, String note,
            String source, LocalDate entryDate, BigDecimal purchasePrice, BigDecimal initialWeightKg,
            String initialHealthStatus, Instant createdAt, Instant updatedAt, Instant deletedAt) { }
    public record GrowthResponse(UUID id, UUID cattleId, LocalDateTime measuredAt, BigDecimal weightKg,
            BigDecimal adgKgPerDay, String note, Instant createdAt) { }
    public record MovementResponse(UUID id, UUID cattleId, UUID fromBarnId, UUID toBarnId,
            LocalDateTime movedAt, String reason, Instant createdAt, Integer toSlotNo) {
        public MovementResponse(UUID id, UUID cattleId, UUID fromBarnId, UUID toBarnId, LocalDateTime movedAt, String reason,
                Instant createdAt) { this(id,cattleId,fromBarnId,toBarnId,movedAt,reason,createdAt,null); }
    }
    public record IntakeResponse(UUID id, UUID cattleId, String source, LocalDate entryDate,
            BigDecimal purchasePrice, BigDecimal initialWeightKg, String initialHealthStatus,
            UUID createdBy, Instant createdAt) { }
    public record HistoryResponse(UUID id, HistoryType type, LocalDateTime occurredAt, Object details) { }
    public record CattleFilter(String code, String search, UUID barnId, UUID productionBatchId, Status status,
            String breed, Integer minAgeMonths, Integer maxAgeMonths) { }
}
