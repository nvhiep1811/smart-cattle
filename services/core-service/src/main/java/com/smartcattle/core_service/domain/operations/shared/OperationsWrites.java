package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedStatus;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.Frequency;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.CatalogStatus;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.ScheduleStatus;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.TargetScope;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

/** Resolved business fields, after command validation; SQL identifiers never cross this boundary. */
public final class OperationsWrites {
    private OperationsWrites() { }

    public record FeedTypeWrite(String name, String unit, BigDecimal kgPerUnit,
                                BigDecimal referencePrice, FeedStatus status) { }
    public record FeedScheduleWrite(UUID barnId, UUID productionBatchId, UUID feedTypeId,
                                    BigDecimal plannedQuantity, LocalTime scheduledTime, LocalDate startDate,
                                    LocalDate endDate, Frequency frequency, UUID assignedMembershipId) { }
    public record FeedLogWrite(UUID barnId, UUID productionBatchId, UUID feedTypeId, UUID scheduleId,
                               LocalDateTime occurrenceAt, LocalDateTime fedAt, BigDecimal quantity, String unit,
                               BigDecimal unitPrice, BigDecimal quantityKg, BigDecimal costAmount, String note,
                               UUID workTaskId, UUID fedBy) {
        public FeedLogWrite(UUID barnId, UUID productionBatchId, UUID feedTypeId, UUID scheduleId,
                            LocalDateTime occurrenceAt, LocalDateTime fedAt, BigDecimal quantity, String unit,
                            BigDecimal unitPrice, BigDecimal quantityKg, BigDecimal costAmount, String note) {
            this(barnId, productionBatchId, feedTypeId, scheduleId, occurrenceAt, fedAt, quantity, unit,
                    unitPrice, quantityKg, costAmount, note, null, null);
        }
    }
    public record CareScheduleWrite(UUID barnId, UUID cattleId, String taskContent, LocalDateTime scheduledAt,
                                    Priority priority, UUID assignedMembershipId) { }
    public record CareRecordWrite(UUID barnId, UUID cattleId, UUID scheduleId, LocalDateTime performedAt,
                                  String content, String result, String note) { }
    public record MedicationWrite(String name, String dosageForm, String unit, String basicInstructions,
                                  int withdrawalPeriodDays, BigDecimal referencePrice, CatalogStatus status) { }
    public record HealthRecordWrite(UUID cattleId, LocalDateTime observedAt, String symptoms,
                                    BigDecimal temperature, Severity severity, String followUp, String note) { }
    public record TreatmentWrite(UUID cattleId, UUID healthRecordId, UUID medicationId,
                                 String conditionDescription, String dosage, LocalDateTime startedAt,
                                 LocalDateTime endedAt, String result, BigDecimal quantityUsed,
                                 BigDecimal unitPrice, BigDecimal costAmount, String medicationName,
                                 String medicationUnit, String dosageForm, String basicInstructions,
                                 Integer withdrawalPeriodDays) { }
    public record VaccinationScheduleWrite(TargetScope targetScope, UUID barnId, String vaccineName,
                                           String preventedDisease, String plannedDosage, LocalDate scheduledDate,
                                           UUID assignedMembershipId, ScheduleStatus status) { }
    public record VaccinationRecordWrite(UUID cattleId, UUID scheduleId, UUID targetId, String vaccineName,
                                         String dosage, LocalDateTime vaccinatedAt, String vaccineLot,
                                         String reaction, String note, UUID executionSessionId) { }
    public record StandaloneTaskWrite(String title, String description, LocalDateTime scheduledAt,
                                      LocalDateTime dueAt, Priority priority, UUID assignedMembershipId) { }
}
