package com.smartcattle.core_service.domain.subscription.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.api.FarmBillingAccess;
import com.smartcattle.core_service.domain.subscription.dto.ActiveSubscriptionDto;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionLifecycleDto.ScheduledChange;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.PlanPolicyRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository.PlanOffer;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionReadRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRenderer;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class SubscriptionRenewalWindowTest {

    private SubscriptionOrderService createService(
            SubscriptionOrderRepository orders,
            SubscriptionReadRepository subscriptions,
            SubscriptionCancellationRepository cancellations,
            UUID farm, UUID user, UUID planId, BigDecimal price) {
        var access = mock(FarmBillingAccess.class);
        var policies = mock(PlanPolicyRepository.class);
        var service = new SubscriptionOrderService(access, orders, subscriptions, cancellations, policies);
        ReflectionTestUtils.setField(service, "preparationMinutes", 15);
        ReflectionTestUtils.setField(service, "renewalWindowDays", 7);

        when(access.lock(farm)).thenReturn(user);
        when(orders.findByKey(eq(farm), eq(user), any(), any())).thenReturn(Optional.empty());
        when(orders.hasUnresolved(farm)).thenReturn(false);
        when(orders.lockOffer(planId)).thenReturn(new SubscriptionOrderRepository.Offer(
                new ServicePlanDto(planId, "PRO", "Pro", price, "VND", 1, false, List.of(), Map.of(), 6L),
                6L, "ACTIVE"));
        when(orders.isDefaultPlan(any())).thenReturn(false);
        when(policies.requireSnapshot(planId)).thenReturn(new PolicySnapshot(planId, 1,
                new EntitlementPolicy(1, Set.of(), new PolicyLimits(300L, 20L))));
        return service;
    }

    @Test
    void renewBlockedWhenMoreThanSevenDaysRemain() {
        UUID farm = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID plan = UUID.randomUUID();
        var orders = mock(SubscriptionOrderRepository.class);
        var subscriptions = mock(SubscriptionReadRepository.class);
        var cancellations = mock(SubscriptionCancellationRepository.class);
        var service = createService(orders, subscriptions, cancellations, farm, user, plan, new BigDecimal("499000"));

        Instant now = Instant.now();
        Instant expiresAt = now.plus(25, ChronoUnit.DAYS);
        when(subscriptions.findActive(eq(farm), any())).thenReturn(Optional.of(new ActiveSubscriptionDto(
                UUID.randomUUID(), farm, plan, "PRO", "Pro",
                now.minus(5, ChronoUnit.DAYS), expiresAt, false,
                new BigDecimal("10000"), 1, expiresAt.minus(7, ChronoUnit.DAYS))));
        when(cancellations.scheduledChanges(farm)).thenReturn(List.of());

        assertThatThrownBy(() -> service.prepare(farm, "renew-early",
                new PrepareSubscriptionOrderRequest(plan, 6L, Operation.RENEW)))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUBSCRIPTION_STATE_CHANGED);
    }

    @Test
    void renewAllowedWithinSevenDaysOfExpiry() {
        UUID farm = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID plan = UUID.randomUUID();
        var orders = mock(SubscriptionOrderRepository.class);
        var subscriptions = mock(SubscriptionReadRepository.class);
        var cancellations = mock(SubscriptionCancellationRepository.class);
        var service = createService(orders, subscriptions, cancellations, farm, user, plan, new BigDecimal("499000"));

        Instant now = Instant.now();
        Instant expiresAt = now.plus(5, ChronoUnit.DAYS);
        when(subscriptions.findActive(eq(farm), any())).thenReturn(Optional.of(new ActiveSubscriptionDto(
                UUID.randomUUID(), farm, plan, "PRO", "Pro",
                now.minus(25, ChronoUnit.DAYS), expiresAt, false,
                new BigDecimal("10000"), 1, expiresAt.minus(7, ChronoUnit.DAYS))));
        when(cancellations.scheduledChanges(farm)).thenReturn(List.of());

        var prepared = service.prepare(farm, "renew-due",
                new PrepareSubscriptionOrderRequest(plan, 6L, Operation.RENEW));
        assertThat(prepared.operation()).isEqualTo(Operation.RENEW);
        assertThat(prepared.offer().price()).isEqualByComparingTo("499000");
    }

    @Test
    void changeBlockedWhenAnotherChangeIsAlreadyScheduled() {
        UUID farm = UUID.randomUUID();
        UUID user = UUID.randomUUID();
        UUID currentPlan = UUID.randomUUID();
        UUID targetPlan = UUID.randomUUID();
        var orders = mock(SubscriptionOrderRepository.class);
        var subscriptions = mock(SubscriptionReadRepository.class);
        var cancellations = mock(SubscriptionCancellationRepository.class);
        var service = createService(orders, subscriptions, cancellations, farm, user, targetPlan, new BigDecimal("999000"));

        Instant now = Instant.now();
        Instant expiresAt = now.plus(20, ChronoUnit.DAYS);
        when(subscriptions.findActive(eq(farm), any())).thenReturn(Optional.of(new ActiveSubscriptionDto(
                UUID.randomUUID(), farm, currentPlan, "PRO", "Pro",
                now.minus(10, ChronoUnit.DAYS), expiresAt, false,
                new BigDecimal("10000"), 1, expiresAt.minus(7, ChronoUnit.DAYS))));
        when(cancellations.scheduledChanges(farm)).thenReturn(List.of(new ScheduledChange(
                UUID.randomUUID(), UUID.randomUUID(), targetPlan, "Enterprise",
                expiresAt, expiresAt.plus(30, ChronoUnit.DAYS))));

        assertThatThrownBy(() -> service.prepare(farm, "change-stack",
                new PrepareSubscriptionOrderRequest(targetPlan, 6L, Operation.CHANGE)))
                .isInstanceOf(AppException.class)
                .extracting(e -> ((AppException) e).getErrorCode())
                .isEqualTo(ErrorCode.SUBSCRIPTION_STATE_CHANGED);
    }

    @Test
    void expiryReminderIncludesCurrentRenewalPriceAndRendersCleanly() {
        var repo = mock(SubscriptionEmailRepository.class);
        var outbox = mock(EmailOutboxService.class);
        var allocations = mock(OwnerFreeAllocationRepository.class);
        var props = new EmailProperties("smtp", "noreply@smartcattle.vn", "help@smartcattle.vn", null, "vi", null);
        var publisher = new SubscriptionLifecycleEmailPublisher(repo, outbox, props, allocations);

        UUID farm = UUID.randomUUID();
        UUID sub = UUID.randomUUID();
        UUID plan = UUID.randomUUID();
        Instant expiry = Instant.parse("2027-01-30T07:17:31Z");

        when(repo.verifiedOwner(farm)).thenReturn("owner@gmail.com");
        when(repo.planOffer(plan)).thenReturn(new PlanOffer("Pro", new BigDecimal("499000.00"), 1, "ACTIVE"));
        when(allocations.policyActive()).thenReturn(true);
        when(allocations.hasDefaultProof(farm)).thenReturn(false);

        publisher.expiryReminder(farm, sub, plan, expiry, 7, false);

        var captor = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(eq("subscription-expiry:" + sub + ":P7D"), captor.capture());
        EmailTemplateRequest req = captor.getValue();
        assertThat(req.template()).isEqualTo(EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER);
        assertThat(req.variables().get("renewalPrice")).contains("499").contains("tháng");

        var rendered = new EmailTemplateRenderer(Locale.forLanguageTag("vi")).render(req);
        assertThat(rendered.body()).contains("499");
        assertThat(rendered.htmlBody()).contains("Giá gia hạn kỳ tới");
    }
}
