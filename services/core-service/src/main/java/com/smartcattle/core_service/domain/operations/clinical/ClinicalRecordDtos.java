package com.smartcattle.core_service.domain.operations.clinical;

import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;

public final class ClinicalRecordDtos {
    private ClinicalRecordDtos() { }
    public interface Command { Long expectedVersion(); String reason(); }
    public record CompleteTreatment(
            @NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason,
            @NotNull LocalDateTime endedAt, @NotBlank @Size(max=2000) String result) implements Command { }
    public record CareValues(@NotBlank @Size(max=2000) String content,
            @NotBlank @Size(max=2000) String result, @Size(max=2000) String note) { }
    public record HealthValues(@NotBlank @Size(max=2000) String symptoms,
            @Digits(integer=3,fraction=2) BigDecimal temperature, @NotNull Severity severity,
            @Size(max=2000) String followUp, @Size(max=2000) String note) { }
    public record TreatmentValues(@NotBlank @Size(max=2000) String conditionDescription,
            @NotBlank @Size(max=2000) String dosage, LocalDateTime endedAt, @Size(max=2000) String result,
            @DecimalMin(value="0",inclusive=false) @Digits(integer=12,fraction=6) BigDecimal quantityUsed,
            @DecimalMin("0") @Digits(integer=17,fraction=6) BigDecimal unitPrice) { }
    public record VaccinationValues(@NotBlank @Size(max=500) String dosage, @Size(max=200) String vaccineLot,
            @Size(max=2000) String reaction, @Size(max=2000) String note) { }
    public record CareCorrection(@NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason, @NotNull @Valid CareValues values) implements Command { }
    public record HealthCorrection(@NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason, @NotNull @Valid HealthValues values) implements Command { }
    public record TreatmentCorrection(@NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason, @NotNull @Valid TreatmentValues values) implements Command { }
    public record VaccinationCorrection(@NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason, @NotNull @Valid VaccinationValues values) implements Command { }
    public record VoidRequest(@NotNull @PositiveOrZero @JsonDeserialize(using=ClinicalVersionDeserializer.class) Long expectedVersion,
            @NotBlank @Size(max=2000) String reason) implements Command { }
    public record VoidResult(UUID id, ClinicalRecordKind recordType, String recordStatus, long recordVersion) { }
    public record Change(UUID id, UUID recordId, String recordType, String operation,
            long beforeVersion, long afterVersion,
            @JsonProperty("before") JsonNode beforeSnapshot, @JsonProperty("after") JsonNode afterSnapshot,
            String reason, UUID actorId, Instant recordedAt) { }
}
