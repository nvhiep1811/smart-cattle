package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository.Candidate;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository.Active;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class SubscriptionExpiryReminderService {
    private static final int BATCH_SIZE = 50;
    private final SubscriptionExpiryReminderRepository queries;
    private final PlatformTransactionManager transactions;
    private final SubscriptionLifecycleEmailPublisher emails;

    @Scheduled(fixedDelayString = "${app.subscription.email-reminders.scan-delay:PT30M}")
    public void scan() {
        scanAt(Instant.now());
    }

    public void scanAt(Instant now) {
        Instant horizon = now.plus(7, ChronoUnit.DAYS);
        Candidate cursor = null;
        TransactionTemplate transaction = new TransactionTemplate(transactions);
        while (true) {
            List<Candidate> batch = due(horizon, now, cursor);
            if (batch.isEmpty()) return;
            for (Candidate candidate : batch) {
                try {
                    transaction.executeWithoutResult(status -> evaluate(candidate, now));
                } catch (RuntimeException failure) {
                    log.warn("Subscription reminder {} will be retried: {}", candidate.id(),
                            failure.getClass().getSimpleName());
                }
            }
            if (batch.size() < BATCH_SIZE) return;
            cursor = batch.getLast();
        }
    }

    private List<Candidate> due(Instant horizon, Instant now, Candidate cursor) {
        return queries.due(horizon, now, cursor, BATCH_SIZE);
    }

    private void evaluate(Candidate candidate, Instant now) {
        queries.lockFarm(candidate.farmId());
        Active active = queries.lockActive(candidate.id(), candidate.farmId())
                .stream().findFirst().orElse(null);
        if (active == null || active.defaultPlan() || !active.expiryAt().equals(candidate.expiryAt())
                || !active.expiryAt().isAfter(now)) return;
        boolean futurePaidRights = Boolean.TRUE.equals(queries.hasFuturePaidRights(candidate.farmId(), Timestamp.from(active.expiryAt())));
        if (futurePaidRights) return;
        boolean cancellationPending = Boolean.TRUE.equals(queries.hasPendingCancellation(candidate.farmId(), active.id()));
        Instant oneDayBefore = active.expiryAt().minus(1, ChronoUnit.DAYS);
        int days = now.isBefore(oneDayBefore) ? 7 : 1;
        emails.expiryReminder(candidate.farmId(), active.id(), active.planId(), active.expiryAt(),
                days, cancellationPending);
    }
}
