package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.DueChange;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository.Active;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Service;

/** Activates paid plan changes only when their previously recorded effective time arrives. */
@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionChangeActivationService {
    private static final int BATCH_LIMIT = 50;

    private final SubscriptionChangeActivationRepository queries;
    private final PlatformTransactionManager transactionManager;
    private final SubscriptionLifecycleEmailPublisher emails;

    public void activateDue() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        DueChange cursor = null;
        while (true) {
            List<DueChange> batch = cursor == null
                    ? queries.firstDue(BATCH_LIMIT)
                    : queries.dueAfter(cursor, BATCH_LIMIT);
            if (batch.isEmpty()) return;

            for (DueChange change : batch) {
                try {
                    transaction.executeWithoutResult(status -> activateOne(change.id()));
                } catch (RuntimeException failure) {
                    log.warn("Could not activate scheduled subscription change {}: {}", change.id(), failure.getMessage());
                }
            }
            if (batch.size() < BATCH_LIMIT) return;
            cursor = batch.getLast();
        }
    }

    private void activateOne(UUID changeId) {
        queries.setLocalLockTimeout();
        var change = queries.findChange(changeId)
                .stream().findFirst().orElse(null);
        if (change == null || !"SCHEDULED".equals(change.status())) return;
        queries.lockFarm(change.farmId());
        var locked = queries.lockChange(change)
                .stream().findFirst().orElse(null);
        if (locked == null || !"SCHEDULED".equals(locked.status())) return;
        // Renewal can shift a selected change while activation waits for the farm lock.
        if (locked.effectiveAt().isAfter(queries.currentTime())) return;

        Active active = queries.lockActive(locked.farmId()).stream().findFirst().orElse(null);
        if (active != null && locked.planId().equals(active.planId())) {
            if (locked.effectiveAt().equals(active.expiresAt())) {
                queries.extendActive(Timestamp.from(locked.expiresAt()), active.id(),
                        locked.contractedPriceVnd(), locked.contractedBillingPeriodMonths());
                markApplied(locked.id());
                emails.changeApplied(locked.farmId(), locked.id(), locked.planId(), locked.effectiveAt());
                return;
            }
        }
        if (active != null && (active.expiresAt() == null || active.expiresAt().isAfter(locked.effectiveAt()))) {
            throw new AppException(ErrorCode.CONFLICT, "Current subscription has not reached the scheduled change time");
        }
        if (active != null) {
            queries.expireActive(Timestamp.from(locked.effectiveAt()), active.id());
        }
        queries.insertActive(UUID.randomUUID(), locked.farmId(), locked.planId(), Timestamp.from(locked.effectiveAt()),
                Timestamp.from(locked.expiresAt()), locked.contractedPriceVnd(), locked.contractedBillingPeriodMonths());
        markApplied(locked.id());
        emails.changeApplied(locked.farmId(), locked.id(), locked.planId(), locked.effectiveAt());
    }

    private void markApplied(UUID id) {
        queries.markApplied(Timestamp.from(Instant.now()), id);
    }
}
