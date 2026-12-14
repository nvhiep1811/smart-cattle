package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvent.Code;
import com.smartcattle.core_service.domain.notifications.api.NotificationEvents;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.OwnerTerm;
import com.smartcattle.core_service.domain.subscription.entitlement.OwnerPlanTermRepository.Phase;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPlanChangeRepository.ScheduledChange;
import com.smartcattle.core_service.domain.subscription.repository.OwnerPurchaseOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerSubscriptionNoticeRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerSubscriptionNoticeRepository.Recipient;
import com.smartcattle.core_service.domain.subscription.repository.OwnerSubscriptionNoticeRepository.Term;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class OwnerSubscriptionNotices {
    private static final int BATCH_SIZE = 50;
    private final OwnerSubscriptionNoticeRepository repository;
    private final OwnerPurchaseOrderRepository purchases;
    private final OwnerPlanChangeRepository changes;
    private final OwnerPlanTermRepository terms;
    private final EntitlementUsageRepository usage;
    private final NotificationEvents events;
    private final PlatformTransactionManager transactions;

    public void scanAt(Instant at) {
        var tx = new TransactionTemplate(transactions);
        UUID after = null;
        Instant horizon = at.plus(30, ChronoUnit.DAYS);
        while (true) {
            var batch = repository.due(at, horizon, after, BATCH_SIZE);
            for (UUID owner : batch) {
                try {
                    tx.executeWithoutResult(status -> process(owner, at, horizon));
                } catch (RuntimeException failure) {
                    log.warn("Owner plan notices for {} will be retried: {}", owner, failure.getClass().getSimpleName());
                }
            }
            if (batch.size() < BATCH_SIZE) return;
            after = batch.getLast();
        }
    }

    private void process(UUID owner, Instant at, Instant horizon) {
        var anchor = repository.recipient(owner, null).orElse(null);
        if (anchor == null) return;
        repository.lockFarm(anchor.farm());
        purchases.lockPurchases(owner);
        var recipient = repository.recipient(owner, anchor.farm()).orElse(null);
        if (recipient == null) return;
        var term = repository.latestPaid(owner, at).orElse(null);
        if (term == null || term.end().isAfter(horizon) || repository.hasPaidSuccessor(owner, term.end())) return;
        if (at.isBefore(term.end())) {
            int days = !at.isBefore(term.end().minus(1, ChronoUnit.DAYS)) ? 1
                    : !at.isBefore(term.end().minus(7, ChronoUnit.DAYS)) ? 7 : 30;
            // T13: monthly terms remind ONLY at 7 and 1 days (never 30, even for 28-day February terms).
            if (term.billingPeriodMonths() == 1 && days == 30) {
                return;
            }
            reminder(owner, recipient, term, days);
            return;
        }

        if (at.isBefore(term.end().plus(OwnerPlanTermRepository.GRACE))) {
            publish(owner, recipient, term.id(), Code.SUBSCRIPTION_GRACE_STARTED, "grace",
                    Map.of("endsAt", term.end().plus(OwnerPlanTermRepository.GRACE).toString()));
            return;
        }
        var coverage = terms.accessAt(owner, at).orElse(null);
        if (coverage == null || coverage.phase() != Phase.RETURNED_FREE) return;
        publish(owner, recipient, term.id(), Code.SUBSCRIPTION_RETURNED_TO_FREE, "free", Map.of());
        if (coverage.term().snapshot().policy().schemaVersion() < 4
                && usage.countForOwner(owner, at, null).exceeds(coverage.term().snapshot().policy().limits())) {
            publish(owner, recipient, term.id(), Code.SUBSCRIPTION_OVER_LIMIT, "over-limit", Map.of());
        }
    }

    private void reminder(UUID owner, Recipient recipient, Term term, int days) {
        Map<String, Object> params = new HashMap<>();
        params.put("planName", term.name());
        if (term.cows() != null) params.put("cows", term.cows());
        params.put("billingPeriodMonths", term.billingPeriodMonths());
        params.put("endsAt", term.end().toString());
        params.put("days", days);
        changes.pending(owner, term.id()).ifPresent(next -> {
            params.put("nextPlanName", next.planName());
            if (next.cows() != null) {
                params.put("nextCows", next.cows());
                try {
                    purchases.pricing(next.planId()).map(p -> p.formula().quote(next.cows()).priceVnd())
                            .filter(price -> price > 0).ifPresent(price -> params.put("nextPriceVnd", price));
                } catch (AppException | ArithmeticException ignored) {
                    // A changed formula can make the selection unavailable. The renewal endpoint decides the final price.
                }
            } else if (next.billingPeriodMonths() != null) {
                params.put("nextBillingPeriodMonths", next.billingPeriodMonths());
                purchases.fixedPeriodOffer(next.planId(), next.billingPeriodMonths())
                        .filter(o -> !o.defaultPlan() && o.priceVnd() > 0)
                        .ifPresent(o -> params.put("nextPriceVnd", o.priceVnd()));
            }
        });
        publish(owner, recipient, term.id(), Code.SUBSCRIPTION_EXPIRY_REMINDER, "P" + days + "D", params);
    }

    public void upgraded(UUID farm, OwnerTerm term, String name) {
        Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("planName", name);
        if (term.herdSize() != null) params.put("cows", term.herdSize());
        repository.recipient(term.owner(), farm).ifPresent(recipient -> publish(term.owner(), recipient, term.id(),
                Code.SUBSCRIPTION_UPGRADED, "upgraded", params));
    }

    public void scheduled(UUID farm, UUID owner, UUID basis, ScheduledChange choice, Instant now) {
        Map<String, Object> params = new java.util.LinkedHashMap<>();
        params.put("planName", choice.planName());
        if (choice.cows() != null) params.put("cows", choice.cows());
        if (choice.billingPeriodMonths() != null) params.put("billingPeriodMonths", choice.billingPeriodMonths());
        params.put("appliesAt", choice.appliesAt().toString());
        repository.recipient(owner, farm).ifPresent(recipient -> publish(owner, recipient, basis,
                Code.SUBSCRIPTION_DOWNGRADE_SCHEDULED, choice.id() + ":" + now, params));
    }

    public void cancelled(UUID farm, UUID owner, UUID basis, ScheduledChange choice) {
        repository.recipient(owner, farm).ifPresent(recipient -> publish(owner, recipient, basis,
                Code.SUBSCRIPTION_DOWNGRADE_CANCELLED, choice.id().toString(), Map.of()));
    }

    private void publish(UUID owner, Recipient recipient, UUID term, Code code, String occurrence, Map<String, Object> params) {
        if (repository.record(owner, term, code, occurrence)) {
            events.publish(new NotificationEvent(recipient.farm(), owner, recipient.membership(), code, term,
                    occurrence, null, params, Instant.now().plus(23, ChronoUnit.HOURS)));
        }
    }
}
