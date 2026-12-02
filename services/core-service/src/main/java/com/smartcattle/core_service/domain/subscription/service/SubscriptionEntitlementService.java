package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository.Active;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository.ScheduledChange;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Applies a verified payment to the farm entitlement exactly once. */
@Service
@RequiredArgsConstructor
public class SubscriptionEntitlementService {
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final SubscriptionEntitlementRepository queries;
    private final SubscriptionLifecycleEmailPublisher emails;
    private final EntitlementTermRepository terms;

    @Transactional
    public void apply(PendingSettlement settlement) {
        if (settlement.operation() == Operation.UPGRADE) {
            throw new AppException(ErrorCode.CONFLICT, "Upgrade payment requires its bound quote settlement flow");
        }
        if (settlement.policyState() == PolicyState.UNCONFIGURED) {
            // Keep the verified payment journal retryable for explicit reconciliation;
            // a missing new policy is never a grant of legacy or unlimited rights.
            throw new AppException(ErrorCode.CONFLICT, "Verified payment requires a purchased entitlement policy");
        }
        if (settlement.paidAmount() != settlement.expectedAmount() || !"VND".equals(settlement.currency())) {
            throw new AppException(ErrorCode.CONFLICT, "Verified payment does not match the order");
        }
        queries.lockFarm(settlement.farmId());
        Active active = queries.lockActive(settlement.farmId()).stream().findFirst().orElse(null);

        int months = settlement.offer().billingPeriodMonths() == null ? 0 : settlement.offer().billingPeriodMonths();
        if (months < 1 || settlement.offer().price() == null || settlement.offer().price().signum() <= 0) {
            throw new AppException(ErrorCode.CONFLICT, "The paid offer is no longer applicable");
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        if (!recoverCancelledTerm(settlement, active, months, now)) {
            switch (settlement.operation()) {
                case PURCHASE -> purchase(settlement, active, months, now);
                case RENEW -> renew(settlement, active, months, now);
                case CHANGE -> scheduleChange(settlement, active, months, now);
            }
        }
        // A successful later payment takes precedence over an earlier cancellation.
        // The farm lock above serializes this with request/activation transactions.
        List<UUID> superseded = queries.supersedeCancellations(Timestamp.from(now), settlement.farmId());
        for (UUID cancellationId : superseded) {
            Instant effectiveAt = queries.cancellationEffectiveAt(cancellationId).toInstant();
            emails.cancellationResolved(settlement.farmId(), cancellationId, "SUPERSEDED", effectiveAt);
        }
    }

    private boolean recoverCancelledTerm(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active == null) return false;
        UUID basis = settlement.basisSubscriptionId();
        // prepare(PURCHASE) sees no effective term in the expiry-to-default gap.
        // Link that no-basis order only to the expired row being cancelled here.
        if (basis == null && settlement.operation() == Operation.PURCHASE
                && !active.defaultPlan() && active.expiresAt() != null && !active.expiresAt().isAfter(now)) {
            basis = active.id();
        }
        if (basis == null) return false;
        boolean elapsedBasis = active.id().equals(basis)
                && active.expiresAt() != null && !active.expiresAt().isAfter(now);
        if (!active.defaultPlan() && !elapsedBasis) return false;
        boolean cancelledBasis = Boolean.TRUE.equals(queries.hasCancelledBasis(settlement.farmId(), basis, Timestamp.from(now),
                active.defaultPlan(), elapsedBasis));
        if (!cancelledBasis) return false;
        // A verified payment arriving after cancellation must not lose purchased
        // time. Start a full paid term now, never replace a different paid term.
        expire(active, now);
        Instant expiry = plusMonths(now, months);
        UUID subscription = insertActive(settlement.farmId(), settlement.planId(), now, expiry,
                settlement.offer().price(), months);
        appendPolicy(settlement, subscription, now, expiry);
        return true;
    }

    private void purchase(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active != null && !active.defaultPlan()
                && (active.expiresAt() == null || active.expiresAt().isAfter(now)))
            throw conflict("The farm already has a paid subscription");
        if (active != null)
            expire(active, now);
        Instant expiry = plusMonths(now, months);
        UUID subscription = insertActive(settlement.farmId(), settlement.planId(), now, expiry,
                settlement.offer().price(), months);
        appendPolicy(settlement, subscription, now, expiry);
    }

    private void renew(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active == null || active.defaultPlan() || !settlement.planId().equals(active.planId()) || active.expiresAt() == null
                || (!active.expiresAt().isAfter(now) && !active.id().equals(settlement.basisSubscriptionId())))
            throw conflict("The renewal basis is no longer active");
        // A verified payment must not lose its purchased duration to worker delay.
        // Only the persisted, still-current expired basis may recover; never replace another paid term.
        Instant renewalStart = active.expiresAt().isAfter(now) ? active.expiresAt() : now;
        Instant renewedExpiry = plusMonths(renewalStart, months);
        queries.extendActive(Timestamp.from(renewedExpiry), active.id(), settlement.offer().price(), months);

        Duration extension = Duration.between(active.expiresAt(), renewedExpiry);
        terms.shiftScheduled(settlement.farmId(), extension);
        List<ScheduledChange> scheduledChanges = queries.lockScheduledChanges(settlement.farmId());
        for (ScheduledChange change : scheduledChanges) {
            queries.shiftScheduledChange(Timestamp.from(change.effectiveAt().plus(extension)),
                    Timestamp.from(change.expiresAt().plus(extension)), change.id());
        }
        appendPolicy(settlement, active.id(), renewalStart, renewedExpiry);
    }

    private void scheduleChange(PendingSettlement settlement, Active active, int months, Instant now) {
        if (active == null || active.defaultPlan() || active.expiresAt() == null
                || (!active.expiresAt().isAfter(now) && !active.id().equals(settlement.basisSubscriptionId()))
                || settlement.planId().equals(active.planId()))
            throw conflict("The plan change basis is no longer active");
        Instant effectiveAt = active.expiresAt().isAfter(now) ? active.expiresAt() : now;
        Timestamp queuedExpiry = queries.queuedExpiry(settlement.farmId());
        if (queuedExpiry != null && queuedExpiry.toInstant().isAfter(effectiveAt)) {
            effectiveAt = queuedExpiry.toInstant();
        }
        queries.insertScheduledChange(UUID.randomUUID(), settlement.farmId(), settlement.orderId(), settlement.planId(),
                Timestamp.from(effectiveAt), Timestamp.from(plusMonths(effectiveAt, months)), Timestamp.from(now));
        appendPolicy(settlement, null, effectiveAt, plusMonths(effectiveAt, months));
    }

    private void expire(Active active, Instant now) {
        Instant expiresAt = now.isAfter(active.startedAt()) ? now : active.startedAt().plus(1, ChronoUnit.MICROS);
        queries.expireActive(Timestamp.from(expiresAt), active.id());
    }

    private UUID insertActive(UUID farmId, UUID planId, Instant startedAt, Instant expiresAt,
            BigDecimal contractedPriceVnd, Integer billingPeriodMonths) {
        UUID id = UUID.randomUUID();
        queries.insertActive(id, farmId, planId, Timestamp.from(startedAt), Timestamp.from(expiresAt),
                contractedPriceVnd, billingPeriodMonths);
        return id;
    }

    private void appendPolicy(PendingSettlement settlement, UUID subscription, Instant start, Instant end) {
        if (settlement.policyState() == PolicyState.EXPLICIT) {
            terms.append(settlement.farmId(), subscription, settlement.orderId(), settlement.policySnapshot(), start, end);
        } else if (settlement.policyState() == PolicyState.LEGACY_COMPAT) {
            terms.appendLegacy(settlement.farmId(), subscription, settlement.orderId(), settlement.planId(), start, end);
        } else {
            throw new AppException(ErrorCode.CONFLICT, "Purchased entitlement policy is unavailable");
        }
    }

    private Instant plusMonths(Instant value, int months) {
        ZonedDateTime local = value.atZone(BUSINESS_ZONE).plusMonths(months);
        return local.toInstant();
    }

    private AppException conflict(String message) {
        return new AppException(ErrorCode.CONFLICT, message);
    }
}
