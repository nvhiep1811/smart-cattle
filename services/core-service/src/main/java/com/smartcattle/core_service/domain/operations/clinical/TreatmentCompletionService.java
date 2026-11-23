package com.smartcattle.core_service.domain.operations.clinical;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.Change;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.CompleteTreatment;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import com.smartcattle.core_service.domain.operations.health.HealthRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class TreatmentCompletionService {
    private final FarmCommandGuard guard;
    private final ClinicalRecordRepository repository;
    private final OperationsRepository operations;
    private final HealthRepository health;

    @Transactional
    public TreatmentRecord complete(UUID farm, UUID id, String key, CompleteTreatment request) {
        return guard.execute(farm, true, "POST", "/treatment-records/" + id + "/complete", key, request,
                TreatmentRecord.class, () -> {
                    var before = repository.lockTreatment(farm, id);
                    available(before.recordVersion() == request.expectedVersion(), "Clinical record version changed");
                    available("ACTIVE".equals(before.recordStatus()) && before.endedAt() == null,
                            "Only an active unfinished treatment can be completed");
                    valid(request.reason().indexOf('\0') < 0 && request.result().indexOf('\0') < 0,
                            "Invalid clinical text");
                    health.actualCattle(farm, before.cattleId(), request.endedAt());
                    valid(!request.endedAt().isBefore(before.startedAt()), "Treatment end precedes start");
                    available(repository.completeTreatment(farm, id, before.recordVersion(), request.endedAt(), request.result().strip()),
                            "Clinical record version changed");
                    var after = operations.getTreatmentRecord(farm, id);
                    UUID actor = guard.authorize(farm, true);
                    repository.appendTreatmentChange(farm, actor, request.reason().strip(), before, after);
                    operations.audit(farm, actor, "COMPLETE", Table.TREATMENT_RECORD, id, request.reason().strip());
                    return after;
                });
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Change> changes(UUID farm, UUID id, int page, int size) {
        guard.authorize(farm, true);
        operations.getTreatmentRecord(farm, id);
        return repository.treatmentChanges(farm, id, page, size);
    }
}
