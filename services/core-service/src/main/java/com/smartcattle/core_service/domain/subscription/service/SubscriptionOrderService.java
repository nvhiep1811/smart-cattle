package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.subscription.dto.ActiveSubscriptionDto;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
@RequiredArgsConstructor
public class SubscriptionOrderService {
    private final FarmBillingAccess access;
    private final SubscriptionOrderRepository orders;
    private final SubscriptionReadRepository subscriptions;
    private final SubscriptionCancellationRepository cancellations;
    private final PlanPolicyRepository policies;
    @Value("${app.subscription.orders.preparation-minutes:15}")
    private int preparationMinutes;
    @Value("${app.subscription.renewal.window-days:7}")
    private int renewalWindowDays = 7;

    @Transactional
    public SubscriptionOrderDto prepare(UUID farm, String key, PrepareSubscriptionOrderRequest request) {
        UUID actor = access.lock(farm);
        if (request.operation() == Operation.UPGRADE) throw conflict("An upgrade requires its bound quote acceptance flow");
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw new AppException(ErrorCode.INVALID_INPUT);
        if (preparationMinutes < 1 || preparationMinutes > 60) throw new IllegalStateException("Invalid order preparation lifetime");
        // Billing access holds the farm lock and rechecks fresh eligibility; acquire catalog lock next.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var existing = orders.findByKey(farm, actor, key, now);
        if (existing.isPresent()) {
            var order = existing.get();
            if (!order.offer().id().equals(request.planId()) || order.planVersion() != request.expectedPlanVersion()
                    || order.operation() != request.operation()) throw conflict("Idempotency key belongs to a different request");
            return order;
        }
        orders.expireLocalOrders(farm, now);
        if (orders.hasUnresolved(farm)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN, "Farm already has an unresolved subscription order");
        }
        var selected = orders.lockOffer(request.planId());
        var policy = requirePurchasablePolicy(request.planId());
        // Owner-account revocation need not lock this farm. Recheck after the last blocking catalog lock,
        // using fresh billing authorization SQL rather than a previously managed membership/user entity.
        access.lock(farm);
        // Catalog contention must not consume the new order's lifetime or use a stale subscription boundary.
        now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ServicePlanDto offer = selected.plan();
        if (selected.version() != request.expectedPlanVersion()) {
            throw new AppException(ErrorCode.SERVICE_PLAN_VERSION_MISMATCH, "Service plan version changed");
        }
        if (!"ACTIVE".equals(selected.status()) || offer.defaultPlan() || !"VND".equals(offer.currency())
                || offer.price() == null || offer.price().signum() <= 0 || offer.price().stripTrailingZeros().scale() > 0
                || offer.billingPeriodMonths() == null || offer.billingPeriodMonths() <= 0) {
            throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, "Offer cannot be purchased");
        }
        ActiveSubscriptionDto basis = subscriptions.findActive(farm, now).orElse(null);
        boolean paid = basis != null && !orders.isDefaultPlan(basis.planId());
        switch (request.operation()) {
            case PURCHASE -> {
                if (paid) {
                    throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Existing paid subscription requires renewal or change");
                }
                if (!cancellations.scheduledChanges(farm).isEmpty()) {
                    throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "A purchased plan change is still scheduled");
                }
            }
            case RENEW, CHANGE -> {
                if (basis == null || !paid || basis.expiresAt() == null) {
                    throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "A finite active paid subscription is required");
                }
                boolean same = basis.planId().equals(offer.id());
                if ((request.operation() == Operation.RENEW) != same) {
                    throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "Operation does not match selected plan");
                }
                if (!cancellations.scheduledChanges(farm).isEmpty()) {
                    throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "A purchased plan change is already scheduled");
                }
                if (request.operation() == Operation.RENEW && renewalWindowDays >= 0) {
                    Instant renewalOpensAt = basis.expiresAt().minus(renewalWindowDays, ChronoUnit.DAYS);
                    if (now.isBefore(renewalOpensAt)) {
                        throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED,
                                "Renewal opens " + renewalWindowDays + " days before the current term expires");
                    }
                }
            }
        }
        SubscriptionOrderDto order = new SubscriptionOrderDto(UUID.randomUUID(), farm, selected.version(), request.operation(),
                offer, basis == null ? null : basis.id(), (paid && basis != null) ? basis.expiresAt() : null,
                "PREPARED", now, now.plus(preparationMinutes, ChronoUnit.MINUTES), PolicyState.EXPLICIT, policy);
        orders.insert(order, actor, key, policy);
        return order;
    }

    @Transactional(readOnly = true)
    public SubscriptionOrderDto get(UUID farm, UUID id) {
        access.require(farm);
        return orders.find(farm, id, Instant.now()).orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<SubscriptionOrderDto> list(UUID farm, int page, int size) {
        access.require(farm);
        PageResponse.validate(page, size);
        return PageResponse.of(orders.list(farm, Instant.now(), size, (long) page * size), page, size,
                orders.count(farm));
    }

    private com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot requirePurchasablePolicy(UUID planId) {
        try {
            return policies.requireSnapshot(planId);
        } catch (AppException e) {
            if (e.getErrorCode() == ErrorCode.CONFLICT) {
                throw new AppException(ErrorCode.SERVICE_PLAN_NOT_PURCHASABLE, e.getMessage());
            }
            throw e;
        }
    }

    private AppException conflict(String message) { return new AppException(ErrorCode.CONFLICT, message); }
}
