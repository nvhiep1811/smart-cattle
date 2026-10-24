package com.smartcattle.core_service.domain.sync.journal;

import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.sync.journal.SyncOperationProjections.DailyFeedLog;
import com.smartcattle.core_service.domain.sync.journal.SyncOperationProjections.OfflineWorkTask;
import java.util.Objects;
import org.springframework.stereotype.Component;

/** Stateless mapping from authorized online response rows to offline-safe projections. */
@Component
public class SyncOperationProjectionMapper {
    public SyncOperationProjections.FeedType feedType(FeedType source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.FeedType(source.id(), source.farmId(), source.name(),
                source.unit(), source.kgPerUnit(), source.status(), source.createdAt(), source.updatedAt());
    }

    public SyncOperationProjections.FeedingSchedule feedingSchedule(FeedSchedule source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.FeedingSchedule(source.id(), source.farmId(), source.barnId(),
                source.productionBatchId(), source.feedTypeId(), source.plannedQuantity(), source.scheduledTime(),
                source.startDate(), source.endDate(), source.frequency(), source.assignedMembershipId(),
                source.status(), source.createdBy(), source.createdAt(), source.updatedAt(),source.durationMinutes(),source.timePlanVersion(),source.executionRoundId());
    }

    public DailyFeedLog feedLog(FeedLog source) {
        Objects.requireNonNull(source, "source");
        return new DailyFeedLog(source.id(), source.farmId(), source.barnId(), source.productionBatchId(),
                source.feedTypeId(), source.scheduleId(), source.occurrenceAt(), source.fedAt(), source.quantity(),
                source.unit(), source.quantityKg(), source.note(), source.status(), source.voidReason(),
                source.voidedBy(), source.voidedAt(), source.createdBy(), source.createdAt());
    }

    public SyncOperationProjections.CareSchedule careSchedule(CareSchedule source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.CareSchedule(source.id(), source.farmId(), source.barnId(),
                source.cattleId(), source.taskContent(), source.scheduledAt(), source.priority(),
                source.assignedMembershipId(), source.status(), source.createdBy(), source.createdAt(),
                source.updatedAt(), source.durationMinutes(), source.timePlanVersion());
    }

    public SyncOperationProjections.CareRecord careRecord(CareRecord source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.CareRecord(source.id(), source.farmId(), source.barnId(),
                source.cattleId(), source.scheduleId(), source.performedAt(), source.content(), source.result(),
                source.note(), source.createdBy(), source.createdAt(), source.recordStatus(), source.recordVersion(), source.updatedAt());
    }

    public SyncOperationProjections.VaccinationSchedule vaccinationSchedule(VaccinationSchedule source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.VaccinationSchedule(source.id(), source.farmId(), source.targetScope(),
                source.barnId(), source.vaccineName(), source.preventedDisease(), source.plannedDosage(),
                source.scheduledDate(), source.assignedMembershipId(), source.status(), source.createdBy(),
                source.createdAt(), source.updatedAt(), source.scheduledTime(), source.durationMinutes(), source.timePlanVersion());
    }

    public SyncOperationProjections.VaccinationTarget vaccinationTarget(VaccinationTarget source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.VaccinationTarget(source.id(), source.farmId(), source.scheduleId(),
                source.cattleId(), source.selected(), source.status(), source.reason(), source.createdAt(),
                source.updatedAt());
    }

    public SyncOperationProjections.VaccinationRecord vaccinationRecord(VaccinationRecord source) {
        Objects.requireNonNull(source, "source");
        return new SyncOperationProjections.VaccinationRecord(source.id(), source.farmId(), source.cattleId(),
                source.scheduleId(), source.targetId(), source.vaccineName(), source.dosage(), source.vaccinatedAt(),
                source.vaccineLot(), source.reaction(), source.note(), source.createdBy(), source.createdAt(),
                source.executionSessionId(), source.recordStatus(), source.recordVersion(), source.updatedAt());
    }

    public OfflineWorkTask workTask(WorkTask source) {
        Objects.requireNonNull(source, "source");
        return new OfflineWorkTask(source.id(), source.farmId(), source.feedingScheduleId(),
                source.careScheduleId(), source.vaccinationScheduleId(), source.scheduledAt(),
                source.assignedMembershipId(), source.status(), source.createdBy(), source.createdAt(),
                source.updatedAt(), source.sourceType(), source.title(), source.description(), source.dueAt(),
                source.priority(), source.progressPercent(), source.progressNote(), source.result(),
                source.cancellationReason(), source.startedAt(), source.completedAt(), source.version(),
                source.timeSlotId(),source.timingState(),source.plannedStartsAt(),source.plannedEndsAt(),source.timePlanVersion(),source.executionRoundId());
    }
}
