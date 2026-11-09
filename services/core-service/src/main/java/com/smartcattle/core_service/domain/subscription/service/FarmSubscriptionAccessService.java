package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.entity.Farm.Status;
import com.smartcattle.core_service.domain.farm.spi.FarmSubscriptionAccess;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.repository.FarmSubscriptionAccessRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class FarmSubscriptionAccessService implements FarmSubscriptionAccess {
    private final FarmSubscriptionAccessRepository farms;
    private final EntitlementResolver entitlements;
    private final OwnerFreeAllocationRepository allocations;

    @Override
    @Transactional(readOnly = true)
    public void requireWriteAdmission(UUID farmId) {
        ErrorCode denial = writeDenial(farmId);
        if (denial != null) throw new AppException(denial);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean permitsNewBusiness(UUID farmId) {
        return writeDenial(farmId) == null;
    }

    private ErrorCode writeDenial(UUID farmId) {
        if (farmId == null) throw new AppException(ErrorCode.INVALID_INPUT);
        // Rollout is independent of optional commercial quota enforcement.
        if (!allocations.policyActive()) return null;
        State state = resolve(farmId, Instant.now());
        return switch (state) {
            case FREE, PAID -> null;
            case READ_ONLY, PENDING_PAYMENT -> ErrorCode.SUBSCRIPTION_REQUIRED;
            case UNAVAILABLE -> ErrorCode.FORBIDDEN;
        };
    }

    @Override
    @Transactional(readOnly = true, noRollbackFor = AppException.class)
    public State resolve(UUID farmId, Instant at) {
        if (farmId == null || at == null) throw new AppException(ErrorCode.INVALID_INPUT);
        Status status = farms.farmStatus(farmId);
        if (status == Status.PENDING_ACTIVATION) return State.PENDING_PAYMENT;
        if (status != Status.ACTIVE) return State.UNAVAILABLE;
        try {
            var policy = entitlements.resolve(farmId, at);
            // Resolver supplies a finite coverage interval only for recorded paid entitlement terms.
            return policy.effectiveAt() == null ? State.FREE : State.PAID;
        } catch (AppException failure) {
            if (failure.getErrorCode() == ErrorCode.SUBSCRIPTION_REQUIRED) return State.READ_ONLY;
            if (failure.getErrorCode() == ErrorCode.SERVICE_UNAVAILABLE) throw new AppException(ErrorCode.SUBSCRIPTION_POLICY_UNAVAILABLE);
            throw failure;
        }
    }

}
