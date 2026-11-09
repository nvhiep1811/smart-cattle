package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationActivationRepository.Active;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository.Due;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionCancellationActivationService {
    private static final int BATCH_SIZE = 50;
    private final SubscriptionCancellationActivationRepository queries;
    private final SubscriptionCancellationRepository cancellations;
    private final SubscriptionOrderRepository orders;
    private final PlatformTransactionManager transactions;
    private final SubscriptionLifecycleEmailPublisher emails;
    private final OwnerFreeAllocationRepository allocations;

    public void activateDue() {
        Instant cutoff = Instant.now();
        Due cursor = null;
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        while (true) {
            var batch = cancellations.due(cutoff, cursor, BATCH_SIZE);
            if (batch.isEmpty()) return;
            for (Due candidate : batch) {
                try {
                    transaction.executeWithoutResult(status -> activate(candidate));
                } catch (RuntimeException failure) {
                    log.warn("Subscription cancellation {} will be retried", candidate.id(), failure);
                }
            }
            if (batch.size() < BATCH_SIZE) return;
            cursor = batch.getLast();
        }
    }

    private void activate(Due candidate) {
        queries.setLocalLockTimeout();
        orders.lockFarm(candidate.farmId());
        var cancellation = cancellations.lock(candidate.farmId(), candidate.id()).orElse(null);
        Instant now = Instant.now();
        if (cancellation == null || !"SCHEDULED".equals(cancellation.status()) || cancellation.effectiveAt().isAfter(now)) return;
        var active = queries.lockActive(candidate.farmId()).stream().findFirst().orElse(null);
        if (active == null || !active.id().equals(cancellation.subscriptionId())
                || !cancellation.effectiveAt().equals(active.expiresAt())) {
            cancellations.resolve(candidate.id(), "SUPERSEDED", "BASIS_CHANGED", now);
            emails.cancellationResolved(candidate.farmId(), candidate.id(), "SUPERSEDED", cancellation.effectiveAt());
            return;
        }
        orders.expireLocalOrders(candidate.farmId(), now);
        if (cancellations.hasUnresolvedCheckout(candidate.farmId()) || cancellations.hasPendingPayment(candidate.farmId())
                || !cancellations.scheduledChanges(candidate.farmId()).isEmpty()) return;
        boolean defaultAvailable = !allocations.policyActive() || allocations.hasDefaultProof(candidate.farmId());
        UUID defaultPlan = defaultAvailable ? queries.lockDefaultPlans().stream().findFirst()
                .orElseThrow(() -> new AppException(ErrorCode.SERVICE_UNAVAILABLE, "Default plan is unavailable"))
                : null;
        queries.expire(active.id());
        if (defaultAvailable) queries.insertDefault(UUID.randomUUID(), candidate.farmId(), defaultPlan, Timestamp.from(cancellation.effectiveAt()));
        cancellations.resolve(candidate.id(), "APPLIED", defaultAvailable ? "DEFAULT_ENROLLED" : "SUBSCRIPTION_ENDED", now);
        emails.cancellationResolved(candidate.farmId(), candidate.id(), "APPLIED", cancellation.effectiveAt());
    }
}
