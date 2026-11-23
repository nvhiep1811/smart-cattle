package com.smartcattle.core_service.domain.cattle.service;

import com.smartcattle.core_service.domain.catalog.spi.LotPlacementEffects;
import com.smartcattle.core_service.domain.cattle.api.CattleChangePublisher;
import com.smartcattle.core_service.domain.cattle.repository.CattleRepository;
import com.smartcattle.core_service.domain.cattle.spi.CattleIntakeEffects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** One lot, one barn: a lot placed in a barn takes every animal standing there, each with its lot history. */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CattleLotPlacement implements LotPlacementEffects {
    private final CattleRepository repo;
    private final CattleIntakeEffects effects;
    private final CattleChangePublisher changes;

    @Override
    public void placed(UUID farm, UUID actor, UUID lot, UUID barn) {
        for (UUID id : repo.outsideLot(farm, barn, lot)) {
            effects.reassign(farm, id, lot);
            repo.setLot(farm, id, lot);
            repo.audit(farm, id, actor, "UPDATE");
            changes.cattle(actor, repo.get(farm, id));
        }
    }
}
