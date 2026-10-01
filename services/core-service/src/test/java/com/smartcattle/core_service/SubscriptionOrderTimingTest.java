package com.smartcattle.core_service;

import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SubscriptionOrderTimingTest {
    @Test void preparationLifetimeStartsAfterCatalogLockReturns() throws Exception {
        var access = mock(TenantAccessPolicy.class);
        var orders = mock(SubscriptionOrderRepository.class);
        var subscriptions = mock(SubscriptionReadRepository.class);
        var cancellations = mock(SubscriptionCancellationRepository.class);
        var policies = mock(PlanPolicyRepository.class);
        var service = new SubscriptionOrderService(access, orders, subscriptions, cancellations, policies);
        ReflectionTestUtils.setField(service, "preparationMinutes", 15);
        UUID farm = UUID.randomUUID(); UUID plan = UUID.randomUUID(); UUID user = UUID.randomUUID();
        when(policies.requireSnapshot(plan)).thenReturn(new PolicySnapshot(plan, 1,
                new EntitlementPolicy(1, Set.of(), new PolicyLimits(null, null))));
        FarmMembership member = new FarmMembership();
        member.setUser(User.builder().id(user).build());
        when(access.require(farm, true)).thenReturn(member);
        when(orders.findByKey(eq(farm), eq(user), eq("timing"), any())).thenReturn(Optional.empty());
        when(subscriptions.findActive(eq(farm), any())).thenReturn(Optional.empty());
        when(cancellations.scheduledChanges(farm)).thenReturn(List.of());
        AtomicReference<Instant> unlocked = new AtomicReference<>();
        when(orders.lockOffer(plan)).thenAnswer(call -> {
            // Model the delay at the external DB boundary; inspect the real service's returned timestamps.
            Thread.sleep(30);
            unlocked.set(Instant.now());
            return new SubscriptionOrderRepository.Offer(new ServicePlanDto(plan, "PAID", "Paid", new BigDecimal("1000"),
                    "VND", 1, false, List.of(), Map.of(), 0), 0, "ACTIVE");
        });
        var result = service.prepare(farm, "timing", new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE));
        assertThat(result.createdAt()).isAfterOrEqualTo(unlocked.get().minusNanos(1000));
        assertThat(result.expiresAt()).isEqualTo(result.createdAt().plusSeconds(900));
    }
}
