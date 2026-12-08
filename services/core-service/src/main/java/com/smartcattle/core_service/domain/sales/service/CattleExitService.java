package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.sales.repository.CattleExitRepository;
import com.smartcattle.core_service.domain.catalog.api.LotCompletion;
import com.smartcattle.core_service.domain.catalog.api.LotBarnMovements;
import com.smartcattle.core_service.domain.sales.policy.SaleChronologyPolicy;

import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import java.util.Objects;
import java.util.UUID;
import static com.smartcattle.core_service.domain.sales.dto.CattleExitDtos.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class CattleExitService implements com.smartcattle.core_service.domain.operations.spi.CullExitEffects {
    private final CattleRepository cattleRepository;
    private final CattleChangePublisher changes;
    private final FarmCommandGuard guard;
    private final SaleChronologyPolicy chronology;
    private final CattleExitRepository repo;
    private final Validator validator;
    private final LotCompletion lots;
    private final LotBarnMovements lotBarns;
    private final com.smartcattle.core_service.domain.operations.careplan.LotWorkAfterExit lotWork;

    @Transactional
    public Exit confirm(UUID farm,String key,Request request) {
        return guard.execute(farm,true,"POST","/cattle-exits",key,request,Exit.class,()->{
            valid(request!=null,"Request is required");
            Objects.requireNonNull(request);
            valid(validator.validate(request).isEmpty(),"Invalid cattle exit request");
            UUID actor=guard.authorize(farm,true);
            chronology.check(farm,request.cattleId(),request.exitedAt());
            UUID id=UUID.randomUUID();
            repo.insert(farm,actor,id,request);
            UUID lot=chronology.closeAt(farm,request.cattleId(),request.exitedAt());
            repo.markExited(farm,request.cattleId(),actor,id);
            var exited = cattleRepository.get(farm, request.cattleId());
            lotBarns.releaseAfterDeparture(farm, exited.productionBatchId(), exited.barnId(), actor);
            if(lot!=null)lotWork.cowsLeft(farm,lot,lots.completeIfEmpty(farm,lot,actor));
            changes.cattle(actor, exited);
            return repo.get(farm,id);
        });
    }

    @Override
    @Transactional(propagation=Propagation.MANDATORY)
    public void exitByWork(UUID farm,UUID cattle,String exitType,java.time.LocalDateTime at,String reason,UUID confirmedBy) {
        if(cattleRepository.get(farm,cattle).status()!=com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Status.ACTIVE) return;
        var request=new Request(cattle,exitType,at,reason,null);
        chronology.check(farm,cattle,at);
        UUID id=UUID.randomUUID();
        repo.insert(farm,confirmedBy,id,request);
        UUID lot=chronology.closeAt(farm,cattle,at);
        repo.markExited(farm,cattle,confirmedBy,id);
        var exited = cattleRepository.get(farm, cattle);
        lotBarns.releaseAfterDeparture(farm, exited.productionBatchId(), exited.barnId(), confirmedBy);
        if(lot!=null)lotWork.cowsLeft(farm,lot,lots.completeIfEmpty(farm,lot,confirmedBy));
        changes.cattle(confirmedBy, exited);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public Exit get(UUID farm,UUID id) {
        guard.authorize(farm,true);
        return repo.get(farm,id);
    }

    @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
    public PageResponse<Exit> list(UUID farm,int page,int size) {
        guard.authorize(farm,true);
        return repo.list(farm,page,size);
    }
}
