package com.smartcattle.core_service.domain.operations.health;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.UUID;

public final class HealthDtos {
    private HealthDtos() {}
    public enum CatalogStatus {ACTIVE,INACTIVE}
    public enum Severity {MILD,MODERATE,SEVERE}
    public record MedicationRequest(@NotBlank @Size(max=150) String name,@NotBlank @Size(max=100) String dosageForm,
            @NotBlank @Size(max=40) String unit,@NotBlank @Size(max=2000) String basicInstructions,
            @NotNull @Min(0) Integer withdrawalPeriodDays,@NotNull @DecimalMin("0") @Digits(integer=17,fraction=6) BigDecimal referencePrice,CatalogStatus status) {}
    public record MedicationPatch(@Size(min=1,max=150) String name,@Size(min=1,max=100) String dosageForm,
            @Size(min=1,max=40) String unit,@Size(min=1,max=2000) String basicInstructions,
            @Min(0) Integer withdrawalPeriodDays,@DecimalMin("0") @Digits(integer=17,fraction=6) BigDecimal referencePrice,CatalogStatus status) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record Medication(UUID id,UUID farmId,String name,String dosageForm,String unit,String basicInstructions,
            int withdrawalPeriodDays,BigDecimal referencePrice,CatalogStatus status,Instant createdAt,Instant updatedAt) {}
    public record HealthRequest(@NotNull UUID cattleId,@NotNull LocalDateTime observedAt,@NotBlank @Size(max=2000) String symptoms,
            @Digits(integer=3,fraction=2) BigDecimal temperature,@NotNull Severity severity,@Size(max=2000) String followUp,@Size(max=2000) String note) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record HealthRecord(UUID id,UUID farmId,UUID cattleId,LocalDateTime observedAt,String symptoms,BigDecimal temperature,
            Severity severity,String followUp,String note,UUID createdBy,Instant createdAt,String recordStatus,long recordVersion,Instant updatedAt) {
        public HealthRecord {
            if(recordStatus==null)recordStatus="ACTIVE";
            if(updatedAt==null)updatedAt=createdAt;
        }
    }
    public record TreatmentRequest(@NotNull UUID cattleId,UUID healthRecordId,UUID medicationId,
            @NotBlank @Size(max=2000) String conditionDescription,@NotBlank @Size(max=2000) String dosage,
            @NotNull LocalDateTime startedAt,LocalDateTime endedAt,@Size(max=2000) String result,
            @DecimalMin(value="0",inclusive=false) @Digits(integer=12,fraction=6) BigDecimal quantityUsed,
            @DecimalMin("0") @Digits(integer=17,fraction=6) BigDecimal unitPrice) {}
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record TreatmentRecord(UUID id,UUID farmId,UUID cattleId,UUID healthRecordId,UUID medicationId,String conditionDescription,
            String dosage,LocalDateTime startedAt,LocalDateTime endedAt,String result,BigDecimal quantityUsed,BigDecimal unitPrice,BigDecimal costAmount,
            String medicationName,String medicationUnit,String dosageForm,String basicInstructions,Integer withdrawalPeriodDays,UUID createdBy,Instant createdAt,
            String recordStatus,long recordVersion,Instant updatedAt) {
        public TreatmentRecord {
            if(recordStatus==null)recordStatus="ACTIVE";
            if(updatedAt==null)updatedAt=createdAt;
        }
    }
}
