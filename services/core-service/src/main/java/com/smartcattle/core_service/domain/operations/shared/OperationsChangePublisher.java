package com.smartcattle.core_service.domain.operations.shared;

import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import java.util.UUID;

/**
 * Records operation changes inside the producer's existing mutation transaction.
 * Callers retain the farm-first lock; publication must not be deferred or async.
 */
public interface OperationsChangePublisher {
    void feedType(UUID actor, FeedType row);
    void feedingSchedule(UUID actor, FeedSchedule row);
    void feedLog(UUID actor, FeedLog row);
    void careSchedule(UUID actor, CareSchedule row);
    void careRecord(UUID actor, CareRecord row);
    void vaccinationSchedule(UUID actor, VaccinationSchedule row);
    void vaccinationTarget(UUID actor, VaccinationTarget row);
    void vaccinationRecord(UUID actor, VaccinationRecord row);
    void workTask(UUID actor, WorkTask row);
}
