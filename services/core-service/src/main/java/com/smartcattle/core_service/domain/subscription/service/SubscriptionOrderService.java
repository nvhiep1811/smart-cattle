package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionOrderDto;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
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
    private final OwnerPurchaseService ownerPurchases;
    @Value("${app.subscription.orders.preparation-minutes:15}")
    private int preparationMinutes;
    @Value("${app.subscription.renewal.window-days:7}")
    private int renewalWindowDays = 7;

    @Transactional
    public SubscriptionOrderDto prepare(UUID farm, String key, PrepareSubscriptionOrderRequest request) {
        UUID actor = access.lock(farm);
        boolean fixedRequest = request.billingPeriodMonths() != null;
        if (fixedRequest) {
            if (request.herdSize() != null) {
                throw new AppException(ErrorCode.INVALID_INPUT, "Fixed-period orders do not accept herdSize");
            }
            if (request.billingPeriodMonths() != 1 && request.billingPeriodMonths() != 12) {
                throw new AppException(ErrorCode.INVALID_INPUT, "billingPeriodMonths: Must be 1 or 12");
            }
        } else if (request.herdSize() == null ? request.operation() != Operation.RENEW : request.herdSize() < 1) {
            throw new AppException(ErrorCode.INVALID_INPUT, "A positive herd size or billingPeriodMonths is required");
        }
        if (key == null || !key.matches("[A-Za-z0-9._:-]{1,128}")) throw new AppException(ErrorCode.INVALID_INPUT);
        if (preparationMinutes < 1 || preparationMinutes > 60) throw new IllegalStateException("Invalid order preparation lifetime");
        // Billing access holds the farm lock and rechecks fresh eligibility; acquire catalog lock next.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        var existing = orders.findByKey(farm, actor, key, now);
        if (existing.isPresent()) {
            var order = existing.get();
            boolean usesCurrentHerd = order.operation() == Operation.RENEW && request.herdSize() == null && request.billingPeriodMonths() == null;
            boolean periodMismatch = order.billingPeriodMonths() != null || request.billingPeriodMonths() != null
                    ? (!usesCurrentHerd && !Objects.equals(order.billingPeriodMonths(), request.billingPeriodMonths()))
                    : false;
            if (!order.offer().id().equals(request.planId()) || order.planVersion() != request.expectedPlanVersion()
                    || order.operation() != request.operation()
                    || (!usesCurrentHerd && !Objects.equals(order.herdSize(), request.herdSize()))
                    || periodMismatch) {
                throw conflict("Idempotency key belongs to a different request");
            }
            return order;
        }
        orders.expireLocalOrders(farm, now);
        if (orders.hasUnresolved(farm)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_ORDER_ALREADY_OPEN, "Farm already has an unresolved subscription order");
        }
        return switch (request.operation()) {
            case PURCHASE -> ownerPurchases.prepare(farm, actor, key, request, preparationMinutes);
            case RENEW -> ownerPurchases.prepareRenewal(farm, actor, key, request, preparationMinutes, renewalWindowDays);
            case CHANGE -> ownerPurchases.prepareUpgrade(farm, actor, key, request, preparationMinutes);
        };
    }

    @Transactional(readOnly = true)
    public SubscriptionOrderDto get(UUID farm, UUID id) {
        UUID actor = access.require(farm);
        return orders.find(farm, id, Instant.now()).filter(order -> actor.equals(order.ownerUserId())).orElseThrow(() -> new AppException(ErrorCode.SUBSCRIPTION_ORDER_NOT_FOUND));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResponse<SubscriptionOrderDto> list(UUID farm, int page, int size) {
        UUID actor = access.require(farm);
        PageResponse.validate(page, size);
        return PageResponse.of(orders.list(farm, actor, Instant.now(), size, (long) page * size), page, size,
                orders.count(farm, actor));
    }

    private AppException conflict(String message) { return new AppException(ErrorCode.CONFLICT, message); }
}
