package com.smartcattle.core_service.domain.farm.service;

import com.smartcattle.core_service.domain.farm.api.FarmPaidActivation;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import com.smartcattle.core_service.domain.farm.repository.FarmBillingAccessRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class FarmPaidActivationService implements FarmPaidActivation {
    private final FarmBillingAccessRepository farms;

    @Override public Status lock(UUID farmId) { return farms.lockFarm(farmId); }
    @Override public void activatePending(UUID farmId) { farms.activatePending(farmId); }
}
