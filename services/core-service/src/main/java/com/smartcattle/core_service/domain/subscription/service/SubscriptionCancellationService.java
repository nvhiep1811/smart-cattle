package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationRequest;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionLifecycleDto;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionCancellationService {
    private final CattleCommandGuard guard;
    private final TenantAccessPolicy access;
    private final SubscriptionReadRepository subscriptions;
    private final SubscriptionOrderRepository orders;
    private final SubscriptionCancellationRepository cancellations;
    private final SubscriptionLifecycleEmailPublisher emails;

    @Transactional
    public SubscriptionCancellationDto schedule(UUID farm, String key, SubscriptionCancellationRequest request) {
        return guard.execute(farm, true, "POST", "/farms/" + farm + "/subscription/cancellation", key,
                request, SubscriptionCancellationDto.class, () -> {
                    Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
                    var active = subscriptions.findActive(farm, now).orElseThrow(() -> conflict("No active paid term"));
                    if (!active.id().equals(request.subscriptionId()) || active.expiresAt() == null
                            || !active.expiresAt().equals(request.expectedExpiresAt()) || orders.isDefaultPlan(active.planId())) {
                        throw conflict("Subscription basis changed or is not a finite paid term");
                    }
                    orders.expireLocalOrders(farm, now);
                    if (cancellations.hasUnresolvedCheckout(farm) || cancellations.hasPendingPayment(farm)
                            || !cancellations.scheduledChanges(farm).isEmpty()) {
                        throw conflict("Resolve pending payments or purchased plan changes before cancelling");
                    }
                    if (cancellations.hasScheduled(farm)) throw conflict("Cancellation is already scheduled");
                    UUID actor = access.require(farm, true).getUser().getId();
                    SubscriptionCancellationDto scheduled = cancellations.insert(farm, actor, active.id(), active.expiresAt(), now);
                    emails.cancellationScheduled(farm, scheduled.id(), scheduled.effectiveAt());
                    return scheduled;
                });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SubscriptionLifecycleDto lifecycle(UUID farm) {
        access.require(farm, true);
        return new SubscriptionLifecycleDto(subscriptions.findActive(farm, Instant.now()).orElse(null),
                cancellations.scheduledChanges(farm), cancellations.latest(farm).orElse(null));
    }

    private AppException conflict(String message) { return new AppException(ErrorCode.CONFLICT, message); }
}
