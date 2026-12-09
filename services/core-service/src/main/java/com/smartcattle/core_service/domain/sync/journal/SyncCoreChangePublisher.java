package com.smartcattle.core_service.domain.sync.journal;

import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BarnResponse;
import com.smartcattle.core_service.domain.catalog.dto.CatalogDtos.BatchResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CattleResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedLog;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedType;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationSchedule;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationTarget;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.shared.OperationsChangePublisher;
import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;
import com.smartcattle.core_service.domain.catalog.api.CatalogChangePublisher;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.EntityType;
import com.smartcattle.core_service.domain.sync.journal.SyncChange.Operation;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Called after an authorized mutation under the producer's farm-first lock. */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class SyncCoreChangePublisher implements OperationsChangePublisher, CattleChangePublisher, CatalogChangePublisher {
    private final SyncCoreProjectionMapper projections;
    private final SyncOperationProjectionMapper operationProjections;
    private final SyncChangeJournal journal;
    private final JsonMapper json;

    public void cattle(UUID actor, CattleResponse row) {
        upsert(row.farmId(), actor, EntityType.CATTLE, row.id(), projections.cattle(row));
    }
    public void barn(UUID actor, BarnResponse row) {
        upsert(row.farmId(), actor, EntityType.BARN, row.id(), projections.barn(row));
    }
    public void batch(UUID actor, BatchResponse row) {
        upsert(row.farmId(), actor, EntityType.PRODUCTION_BATCH, row.id(), projections.batch(row));
    }
    public void growth(UUID farm, UUID actor, GrowthResponse row) {
        upsert(farm, actor, EntityType.GROWTH_RECORD, row.id(), projections.growth(row));
    }
    public void feedType(UUID actor, FeedType row) {
        upsert(row.farmId(), actor, EntityType.FEED_TYPE, row.id(), operationProjections.feedType(row));
    }
    public void feedingSchedule(UUID actor, FeedSchedule row) {
        upsert(row.farmId(), actor, EntityType.FEEDING_SCHEDULE, row.id(), operationProjections.feedingSchedule(row));
    }
    public void feedLog(UUID actor, FeedLog row) {
        upsert(row.farmId(), actor, EntityType.DAILY_FEED_LOG, row.id(), operationProjections.feedLog(row));
    }
    public void careSchedule(UUID actor, CareSchedule row) {
        upsert(row.farmId(), actor, EntityType.CARE_SCHEDULE, row.id(), operationProjections.careSchedule(row));
    }
    public void careRecord(UUID actor, CareRecord row) {
        upsert(row.farmId(), actor, EntityType.CARE_RECORD, row.id(), operationProjections.careRecord(row));
    }
    public void vaccinationSchedule(UUID actor, VaccinationSchedule row) {
        upsert(row.farmId(), actor, EntityType.VACCINATION_SCHEDULE, row.id(), operationProjections.vaccinationSchedule(row));
    }
    public void vaccinationTarget(UUID actor, VaccinationTarget row) {
        upsert(row.farmId(), actor, EntityType.VACCINATION_TARGET, row.id(), operationProjections.vaccinationTarget(row));
    }
    public void vaccinationRecord(UUID actor, VaccinationRecord row) {
        upsert(row.farmId(), actor, EntityType.VACCINATION_RECORD, row.id(), operationProjections.vaccinationRecord(row));
    }
    public void workTask(UUID actor, WorkTask row) {
        upsert(row.farmId(), actor, EntityType.WORK_TASK, row.id(), operationProjections.workTask(row));
    }
    public void deletedCattle(UUID farm, UUID actor, UUID cattleId) {
        Objects.requireNonNull(actor, "actor");
        journal.append(new SyncChange(farm, EntityType.CATTLE, cattleId, Operation.DELETE, null, null, actor));
    }
    public void deletedBarn(UUID farm, UUID actor, UUID barnId) {
        Objects.requireNonNull(actor, "actor");
        journal.append(new SyncChange(farm, EntityType.BARN, barnId, Operation.DELETE, null, null, actor));
    }
    public void deletedBatch(UUID farm, UUID actor, UUID batchId) {
        Objects.requireNonNull(actor, "actor");
        journal.append(new SyncChange(farm, EntityType.PRODUCTION_BATCH, batchId, Operation.DELETE, null, null, actor));
    }
    private void upsert(UUID farm, UUID actor, EntityType type, UUID id, Object projection) {
        Objects.requireNonNull(actor, "actor");
        journal.append(new SyncChange(farm, type, id, Operation.UPSERT, json.valueToTree(projection), null, actor));
    }
}
