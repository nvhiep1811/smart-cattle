package com.smartcattle.core_service.domain.operations.clinical;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.operations.care.CareDtos.CareRecord;
import com.smartcattle.core_service.domain.operations.clinical.ClinicalRecordDtos.*;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRecord;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRecord;
import com.smartcattle.core_service.domain.operations.health.HealthRepository;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.stock.StockService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos.VaccinationRecord;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class ClinicalCorrectionService {
    private final FarmCommandGuard guard;
    private final ClinicalRecordRepository repository;
    private final OperationsRepository operations;
    private final ClinicalRecordEffects effects;
    private final HealthRepository health;
    private final ObjectMapper json;
    private final StockService stock;

    @Transactional public CareRecord care(UUID farm, UUID id, String key, CareCorrection request) {
        var values = request.values();
        var clean = new CareValues(text(values.content()), text(values.result()), text(values.note()));
        return correct(farm, id, ClinicalRecordKind.CARE, key, request, CareRecord.class,
                () -> operations.getCareRecord(farm, id), before -> repository.correctCare(farm, id, clean));
    }
    @Transactional public HealthRecord health(UUID farm, UUID id, String key, HealthCorrection request) {
        var values = request.values();
        var clean = new HealthValues(text(values.symptoms()), values.temperature(), values.severity(), text(values.followUp()), text(values.note()));
        return correct(farm, id, ClinicalRecordKind.HEALTH, key, request, HealthRecord.class,
                () -> operations.getHealthRecord(farm, id), before -> repository.correctHealth(farm, id, clean));
    }
    @Transactional public TreatmentRecord treatment(UUID farm, UUID id, String key, TreatmentCorrection request) {
        var values = request.values();
        var clean = new TreatmentValues(text(values.conditionDescription()), text(values.dosage()), values.endedAt(), text(values.result()),
                values.quantityUsed(), values.unitPrice());
        return correct(farm, id, ClinicalRecordKind.TREATMENT, key, request, TreatmentRecord.class,
                () -> operations.getTreatmentRecord(farm, id), before -> {
                    available(!repository.treatmentCattleSold(farm, id), "Clinical treatments on sold cattle cannot be modified after sale");
                    BigDecimal cost = null;
                    TreatmentValues persisted = clean;
                    if (before.medicationId() == null) valid(clean.quantityUsed() == null && clean.unitPrice() == null, "No medication cost without medication");
                    else {
                        valid(clean.quantityUsed() != null, "Supply quantityUsed from the corrected snapshot");
                        BigDecimal effectivePrice = clean.unitPrice() != null ? clean.unitPrice() : before.unitPrice();
                        valid(effectivePrice != null, "Supply unitPrice when treatment has no existing unit price");
                        if (stock.hasTreatmentConsumptionPosting(farm, id)) {
                            available(before.quantityUsed() != null && clean.quantityUsed().compareTo(before.quantityUsed()) == 0,
                                    "Cannot alter quantityUsed after physical stock debit; use explicit stock adjustment or physical-return");
                        }
                        cost = clean.quantityUsed().multiply(effectivePrice).setScale(2, RoundingMode.HALF_UP);
                        persisted = new TreatmentValues(clean.conditionDescription(), clean.dosage(), clean.endedAt(),
                                clean.result(), clean.quantityUsed(), effectivePrice);
                    }
                    var end = clean.endedAt() == null ? before.endedAt() : clean.endedAt();
                    if (clean.endedAt() != null && !Objects.equals(clean.endedAt(), before.endedAt())) {
                        health.actualCattle(farm, before.cattleId(), end);
                        valid(!end.isBefore(before.startedAt()), "Treatment end precedes start");
                    }
                    repository.correctTreatment(farm, id, persisted, end, cost);
                });
    }
    @Transactional public VaccinationRecord vaccination(UUID farm, UUID id, String key, VaccinationCorrection request) {
        var values = request.values();
        var clean = new VaccinationValues(text(values.dosage()), text(values.vaccineLot()), text(values.reaction()), text(values.note()));
        return correct(farm, id, ClinicalRecordKind.VACCINATION, key, request, VaccinationRecord.class,
                () -> operations.getVaccinationRecord(farm, id), before -> repository.correctVaccination(farm, id, clean));
    }

    private <T> T correct(UUID farm, UUID id, ClinicalRecordKind kind, String key, Command request,
            Class<T> type, Supplier<T> read, Consumer<T> update) {
        return guard.execute(farm, true, "POST", "/"+kind.collection()+"/"+id+"/corrections", key, request, type, () -> {
            var state = repository.lock(kind, farm, id);
            requireCurrent(state, request);
            T before = read.get();
            update.accept(before);
            available(!json.valueToTree(before).equals(json.valueToTree(read.get())), "Clinical record is unchanged");
            available(repository.finishChange(kind, farm, id, state.version(), false), "Clinical record version changed");
            T after = read.get();
            UUID actor = guard.authorize(farm, true);
            String reason = text(request.reason());
            repository.appendChange(farm, kind, id, actor, "CORRECT", reason, state.version(), before, after);
            operations.audit(farm, actor, "CORRECT", kind.auditType(), id, reason);
            effects.changed(farm, kind, id, actor, reason, false);
            return after;
        });
    }

    @Transactional public VoidResult voidRecord(UUID farm, ClinicalRecordKind kind, UUID id, String key, VoidRequest request) {
        return guard.execute(farm, true, "POST", "/"+kind.collection()+"/"+id+"/void", key, request, VoidResult.class, () -> {
            var state = repository.lock(kind, farm, id);
            requireCurrent(state, request);
            if (kind == ClinicalRecordKind.HEALTH)
                available(!repository.hasActiveTreatment(farm, id), "Void linked active treatments explicitly before voiding this observation");
            if (kind == ClinicalRecordKind.TREATMENT) {
                available(!repository.treatmentCattleSold(farm, id), "Clinical treatments on sold cattle cannot be modified after sale");
                available(!(stock.hasTreatmentConsumptionPosting(farm, id) && repository.treatmentHasWithdrawalRisk(farm, id)),
                        "Cannot void treatment with physical medication consumption and active or unknown withdrawal period; use clinical corrections instead");
            }
            Object before = current(farm, kind, id);
            available(repository.finishChange(kind, farm, id, state.version(), true), "Clinical record version changed");
            UUID actor = guard.authorize(farm, true);
            String reason = text(request.reason());
            repository.appendChange(farm, kind, id, actor, "VOID", reason, state.version(), before, current(farm, kind, id));
            operations.audit(farm, actor, "VOID", kind.auditType(), id, reason);
            effects.changed(farm, kind, id, actor, reason, true);
            return new VoidResult(id, kind, "VOIDED", state.version()+1);
        });
    }

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Change> changes(UUID farm, ClinicalRecordKind kind, UUID id, int page, int size) {
        guard.authorize(farm, true);
        current(farm, kind, id);
        return repository.changes(farm, kind, id, page, size);
    }
    private Object current(UUID farm, ClinicalRecordKind kind, UUID id) {
        return switch (kind) {
            case CARE -> operations.getCareRecord(farm, id);
            case HEALTH -> operations.getHealthRecord(farm, id);
            case TREATMENT -> operations.getTreatmentRecord(farm, id);
            case VACCINATION -> operations.getVaccinationRecord(farm, id);
        };
    }
    private void requireCurrent(ClinicalRecordRepository.State state, Command request) {
        available(state.version() == request.expectedVersion(), "Clinical record version changed");
        available("ACTIVE".equals(state.status()), "Voided clinical record is immutable");
        text(request.reason());
    }
    private static String text(String value) {
        if (value == null) return null;
        valid(value.indexOf('\0') < 0, "Invalid clinical text");
        return value.strip();
    }
}
