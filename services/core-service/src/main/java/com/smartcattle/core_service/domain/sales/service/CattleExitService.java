package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.domain.sales.repository.CattleExitRepository;
import com.smartcattle.core_service.domain.catalog.api.LotCompletion;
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
public class CattleExitService {
    private final CattleRepository cattleRepository;
    private final CattleChangePublisher changes;
    private final FarmCommandGuard guard;
    private final SaleChronologyPolicy chronology;
    private final CattleExitRepository repo;
    private final Validator validator;
    private final LotCompletion lots;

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
            if(lot!=null)lots.completeIfEmpty(farm,lot,actor);
            changes.cattle(actor,cattleRepository.get(farm,request.cattleId()));
            return repo.get(farm,id);
        });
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
