package com.smartcattle.core_service.domain.operations.fcr;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.UUID;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service @RequiredArgsConstructor
public class FcrService {
    private final FarmCommandGuard guard;
    private final OperationsClock clock;
    private final FcrRepository repo;
    private final SubscriptionFeatureGuard subscriptions;
    private final FcrPolicy policy=new FcrPolicy();

    // Read-only analytics: authorize tenant membership without pessimistic row lock on farms table.
    // PostgreSQL MVCC snapshot provides consistent historical read isolation without lock contention.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FcrPolicy.Result evaluate(UUID farm,UUID batch,LocalDateTime from,LocalDateTime to) {
        return evaluateAuthorized(farm,batch,from,to,true);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FcrPolicy.Result evaluateOperational(UUID farm,UUID batch,LocalDateTime from,LocalDateTime to) {
        return evaluateAuthorized(farm,batch,from,to,false);
    }

    private FcrPolicy.Result evaluateAuthorized(UUID farm,UUID batch,LocalDateTime from,LocalDateTime to,boolean ownerOnly) {
        guard.authorize(farm,ownerOnly);
        subscriptions.requireCapability(farm, Capability.FCR_REPORT);
        return evaluatePeriod(farm, batch, from, to);
    }

    // Closing verifies commercial access even on replay, before entering the idempotent command.
    FcrPolicy.Result evaluatePeriod(UUID farm, UUID batch, LocalDateTime from, LocalDateTime to) {
        valid(from!=null&&to!=null&&from.isBefore(to)&&Duration.between(from,to).compareTo(Duration.ofDays(366))<=0
                &&!to.isAfter(clock.now()),"FCR requires a closed historical period of at most 366 days");
        return policy.evaluate(from,to,repo.evidence(farm,batch,from,to));
    }
}
