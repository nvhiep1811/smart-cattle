package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.GrowthResponse;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.CorrectRequest;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Correction;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Detail;
import com.smartcattle.core_service.domain.cattle.dto.GrowthCorrectionDtos.Values;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.repository.GrowthCorrectionRepository;
import com.smartcattle.core_service.domain.cattle.repository.GrowthCorrectionRepository.State;
import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GrowthCorrectionService {
    private final FarmCommandGuard guard;
    private final CattleRepository cattle;
    private final GrowthCorrectionRepository repository;
    private final CattleChangePublisher changes;

    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public Detail detail(UUID farmId, UUID cattleId, UUID growthId) {
        guard.authorize(farmId,false);
        return detail(repository.get(farmId,cattleId,growthId),cattle.growthRecord(farmId,cattleId,growthId));
    }
    @Transactional(readOnly=true, isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Correction> corrections(UUID farmId, UUID cattleId, UUID growthId, int page, int size) {
        UUID actor=guard.authorize(farmId,false);
        PageResponse.validate(page,size);
        requireCorrectionPermission(actor,repository.get(farmId,cattleId,growthId));
        return repository.corrections(farmId,cattleId,growthId,page,size);
    }
    @Transactional
    public Detail correct(UUID farmId, UUID cattleId, UUID growthId, String key, CorrectRequest request) {
        UUID actor=guard.lock(farmId,false);
        State before=repository.get(farmId,cattleId,growthId);
        // Must precede receipt lookup: membership alone does not grant correction permission.
        requireCorrectionPermission(actor,before);
        return guard.execute(farmId,false,"PATCH","/cattle/"+cattleId+"/growth-records/"+growthId,
                key,request,Detail.class,()->{
                    if (!"ACTIVE".equals(before.status())) throw new AppException(ErrorCode.CONFLICT,"Cattle is no longer active");
                    if (before.version()!=request.expectedVersion()) throw new AppException(ErrorCode.CONFLICT,"Growth record version changed");
                    if (request.measuredAt().toLocalDate().isBefore(before.entryDate()))
                        throw new AppException(ErrorCode.INVALID_INPUT,"Measurement precedes intake");
                    Values afterValues=new Values(request.measuredAt(),request.weightKg(),request.note());
                    if (before.values().measuredAt().equals(afterValues.measuredAt())
                            && before.values().weightKg().compareTo(afterValues.weightKg())==0
                            && Objects.equals(before.values().note(),afterValues.note()))
                        throw new AppException(ErrorCode.CONFLICT,"Growth record is unchanged");
                    Instant correctedAt=Instant.now();
                    if (repository.update(before,afterValues,correctedAt)!=1)
                        throw new AppException(ErrorCode.CONFLICT,"Growth record version changed");
                    State after=repository.get(farmId,cattleId,growthId);
                    repository.insertCorrection(actor,request.reason(),after.updatedAt(),before,after);
                    cattle.audit(farmId,cattleId,actor,"GROWTH_CORRECTION");
                    GrowthResponse growth=cattle.growthRecord(farmId,cattleId,growthId);
                    changes.growth(farmId,actor,growth);
                    return detail(after,growth);
                });
    }
    private void requireCorrectionPermission(UUID actor, State state) {
        String role=repository.currentRole(state.farmId(),actor);
        if (!"FARM_OWNER".equals(role) && !("FIELD_WORKER".equals(role) && actor.equals(state.createdBy())))
            throw new AppException(ErrorCode.FORBIDDEN);
    }
    private Detail detail(State state, GrowthResponse growth) {
        return new Detail(growth.id(),growth.cattleId(),growth.measuredAt(),growth.weightKg(),growth.adgKgPerDay(),
                growth.note(),state.createdAt(),state.createdBy(),state.updatedAt(),state.version());
    }
}
