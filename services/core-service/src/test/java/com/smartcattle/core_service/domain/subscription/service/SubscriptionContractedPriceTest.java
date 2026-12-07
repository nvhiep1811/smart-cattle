package com.smartcattle.core_service.domain.subscription.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository.Active;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SubscriptionContractedPriceTest {

    @Test
    void purchaseSnapshotsOfferPriceAndBillingPeriodOntoFarmSubscription() {
        var repo = mock(SubscriptionEntitlementRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var terms = mock(EntitlementTermRepository.class);
        var service = new SubscriptionEntitlementService(repo, emails, terms);

        UUID farm = UUID.randomUUID();
        UUID plan = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        BigDecimal paidPrice = new BigDecimal("10000.00");
        var offer = new ServicePlanDto(plan, "PRO", "Pro", paidPrice, "VND", 1, false, List.of(), Map.of(), 4L);

        var settlement = new PendingSettlement(
                settlementId, order, UUID.randomUUID(), farm, "VERIFIED_PENDING_APPLY",
                10000L, 10000L, "VND", "VERIFIED",
                "PAYOS", 1001L, "link-1", "ref-1",
                Operation.PURCHASE, plan, offer,
                null, null, PolicyState.LEGACY_COMPAT, null);

        when(repo.lockActive(farm)).thenReturn(List.of());
        when(repo.supersedeCancellations(any(), eq(farm))).thenReturn(List.of());

        service.apply(settlement);

        verify(repo).insertActive(any(), eq(farm), eq(plan), any(), any(), eq(paidPrice), eq(1));
    }

    @Test
    void renewUpdatesContractedPriceFromSettledOrderOffer() {
        var repo = mock(SubscriptionEntitlementRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var terms = mock(EntitlementTermRepository.class);
        var service = new SubscriptionEntitlementService(repo, emails, terms);

        UUID farm = UUID.randomUUID();
        UUID plan = UUID.randomUUID();
        UUID activeSub = UUID.randomUUID();
        UUID order = UUID.randomUUID();
        UUID settlementId = UUID.randomUUID();
        BigDecimal paidPrice = new BigDecimal("499000.00");
        var offer = new ServicePlanDto(plan, "PRO", "Pro", paidPrice, "VND", 1, false, List.of(), Map.of(), 6L);

        var settlement = new PendingSettlement(
                settlementId, order, UUID.randomUUID(), farm, "VERIFIED_PENDING_APPLY",
                499000L, 499000L, "VND", "VERIFIED",
                "PAYOS", 1002L, "link-2", "ref-2",
                Operation.RENEW, plan, offer,
                activeSub, Instant.now().plusSeconds(86400), PolicyState.LEGACY_COMPAT, null);

        when(repo.lockActive(farm)).thenReturn(List.of(
                new Active(activeSub, plan, Instant.now().minusSeconds(3600), Instant.now().plusSeconds(86400), false)));
        when(repo.lockScheduledChanges(farm)).thenReturn(List.of());
        when(repo.supersedeCancellations(any(), eq(farm))).thenReturn(List.of());

        service.apply(settlement);

        verify(repo).extendActive(any(), eq(activeSub), eq(paidPrice), eq(1));
    }
}
