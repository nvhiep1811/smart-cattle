package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.FarmFreeEligibility;
import com.smartcattle.core_service.domain.farm.spi.FreeEligibility;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OwnerFreeEligibilityService implements FarmFreeEligibility {
    private final OwnerFreeAllocationRepository allocations;

    @Override
    @Transactional(readOnly = true)
    public boolean activePolicy() {
        return allocations.policyActive();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockCreationPolicy() {
        return allocations.lockCreationPolicy();
    }

    @Override
    @Transactional(readOnly = true)
    public FreeEligibility inspect(UUID ownerId) {
        if (ownerId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        return allocations.inspect(ownerId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void claim(UUID ownerId, UUID farmId) {
        if (ownerId == null || farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        allocations.lockEnabledOwner(ownerId);
        if (!allocations.lockCreationPolicy()) throw new AppException(ErrorCode.SERVICE_UNAVAILABLE);
        if (!allocations.ownsAdmissibleFarm(ownerId, farmId)) throw new AppException(ErrorCode.FORBIDDEN);
        FreeEligibility eligibility = allocations.inspect(ownerId);
        if (farmId.equals(eligibility.allocatedFarmId())) return;
        if (!eligibility.eligible()) throw new AppException(ErrorCode.FREE_ALLOCATION_UNAVAILABLE);
        allocations.insert(ownerId, farmId);
    }
}
