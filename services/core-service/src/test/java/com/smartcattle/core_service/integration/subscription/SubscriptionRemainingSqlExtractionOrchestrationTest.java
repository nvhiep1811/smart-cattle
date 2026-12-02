package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationDto;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.CoverageIssue;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.LegacyCoverageReport;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementPolicyCodec;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementReadinessService;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewService;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.OwnerFreeAllocationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionCancellationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionChangeActivationRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEntitlementRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionExpiryReminderRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionOrderRepository;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionCancellationActivationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionChangeActivationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionEntitlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionExpiryReminderService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionLifecycleEmailPublisher;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Pins service policy and transaction ordering separately from repository SQL contracts. */
class SubscriptionRemainingSqlExtractionOrchestrationTest {
    private static final UUID FARM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID PLAN = UUID.fromString("00000000-0000-0000-0000-000000000003");
    private static final UUID ORDER = UUID.fromString("00000000-0000-0000-0000-000000000004");
    private static final Instant NOW = Instant.parse("2026-10-13T01:02:03Z");

    @Test void readinessKeepsLegacyBlockersFirstAndDeduplicatesAfterPolicyChecks() {
        var queries = mock(EntitlementReadinessRepository.class);
        var legacy = mock(LegacyEntitlementReviewService.class);
        var existing = new CoverageIssue(FARM, ORDER, "INVALID_EXPLICIT_SNAPSHOT");
        when(legacy.inspect()).thenReturn(new LegacyCoverageReport(NOW, 0, 0, List.of(existing, existing)));
        when(queries.legacyReviewed()).thenReturn(null);
        when(queries.configuredDefaultCount()).thenReturn(0L);
        when(queries.hasUnconfiguredOfferedPolicy()).thenReturn(true);
        var result = new EntitlementReadinessService(queries, legacy).validate();
        assertThat(result.ready()).isFalse();
        assertThat(result.blockers()).containsExactly(existing,
                new CoverageIssue(null, null, "LEGACY_REVIEW_REQUIRED"),
                new CoverageIssue(null, null, "UNCONFIGURED_DEFAULT_POLICY"),
                new CoverageIssue(null, null, "UNCONFIGURED_OFFERED_POLICY"));
        var order = inOrder(legacy, queries);
        order.verify(legacy).inspect();
        order.verify(queries).legacyReviewed();
        order.verify(queries).configuredDefaultCount();
        order.verify(queries).hasUnconfiguredOfferedPolicy();
    }

    @Test void legacyReviewLocksBeforeAssessmentAndRechecksBeforeRolloutMark() {
        var queries = mock(LegacyEntitlementReviewRepository.class);
        when(queries.migrationCutoff()).thenReturn(Timestamp.from(NOW));
        when(queries.termCount()).thenReturn(0L);
        when(queries.dispatchedOrderCount()).thenReturn(0L);
        var candidate = new LegacyEntitlementReviewRepository.Candidate(FARM, PLAN, ID, ORDER, NOW, NOW.plusSeconds(60));
        when(queries.candidates()).thenReturn(List.of(candidate), List.of());
        new LegacyEntitlementReviewService(queries, new EntitlementPolicyCodec()).review();
        var order = inOrder(queries);
        order.verify(queries).lockRollout();
        order.verify(queries).lockFarms();
        order.verify(queries).migrationCutoff();
        order.verify(queries).candidates();
        order.verify(queries).insertLegacyTerm(any(UUID.class), eq(FARM), eq(PLAN), eq(ID), eq(ORDER), eq(Timestamp.from(NOW)), eq(Timestamp.from(NOW.plusSeconds(60))));
        order.verify(queries).markInventoryReviewed(any(Timestamp.class));
        order.verify(queries).migrationCutoff();
        order.verify(queries).candidates();
        order.verify(queries).markLegacyReviewed();
    }

    @Test void legacyReviewDoesNotMarkRolloutIfFinalCoverageBecomesBlocked() {
        var queries = mock(LegacyEntitlementReviewRepository.class);
        when(queries.migrationCutoff()).thenReturn(Timestamp.from(NOW));
        when(queries.termCount()).thenReturn(0L);
        when(queries.dispatchedOrderCount()).thenReturn(0L);
        when(queries.unconfiguredOrders()).thenReturn(List.of(), List.of(new CoverageIssue(FARM, ORDER, "UNCONFIGURED_ORDER")));
        assertThatThrownBy(() -> new LegacyEntitlementReviewService(queries, new EntitlementPolicyCodec()).review())
                .isInstanceOf(AppException.class).hasMessage("Purchased coverage changed during legacy review");
        verify(queries).markInventoryReviewed(any(Timestamp.class));
        verify(queries, never()).markLegacyReviewed();
    }

    @Test void unconfiguredSettlementFailsBeforeFarmLockOrAnyGrant() {
        var queries = mock(SubscriptionEntitlementRepository.class);
        var terms = mock(EntitlementTermRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        assertThatThrownBy(() -> new SubscriptionEntitlementService(queries, emails, terms)
                .apply(settlement(Operation.PURCHASE, PolicyState.UNCONFIGURED)))
                .isInstanceOf(AppException.class).hasMessage("Verified payment requires a purchased entitlement policy");
        verifyNoInteractions(queries, terms, emails);
    }

    @Test void renewalShiftsTermCoverageBeforeLockedChangesAndAppendsBeforeCancellationResolution() {
        var queries = mock(SubscriptionEntitlementRepository.class);
        var terms = mock(EntitlementTermRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        Instant expiry = Instant.parse("2030-01-31T16:00:00Z");
        Instant renewed = Instant.parse("2030-02-28T16:00:00Z");
        when(queries.lockActive(FARM)).thenReturn(List.of(new SubscriptionEntitlementRepository.Active(ID, PLAN, NOW, expiry, false)));
        when(queries.lockScheduledChanges(FARM)).thenReturn(List.of(new SubscriptionEntitlementRepository.ScheduledChange(ORDER, expiry, renewed)));
        new SubscriptionEntitlementService(queries, emails, terms).apply(settlement(Operation.RENEW, PolicyState.LEGACY_COMPAT));
        var order = inOrder(queries, terms);
        order.verify(queries).lockFarm(FARM);
        order.verify(queries).lockActive(FARM);
        order.verify(queries).extendActive(Timestamp.from(renewed), ID, new BigDecimal("100"), 1);
        order.verify(terms).shiftScheduled(FARM, Duration.ofDays(28));
        order.verify(queries).lockScheduledChanges(FARM);
        order.verify(queries).shiftScheduledChange(Timestamp.from(renewed), Timestamp.from(renewed.plusSeconds(28 * 86400L)), ORDER);
        order.verify(terms).appendLegacy(FARM, ID, ORDER, PLAN, expiry, renewed);
        order.verify(queries).supersedeCancellations(any(Timestamp.class), eq(FARM));
        verifyNoInteractions(emails);
    }

    @Test void reminderKeepsPerCandidateTransactionAndPublishesOnlyAfterLockedLiveChecks() {
        var queries = mock(SubscriptionExpiryReminderRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transactions = mock(PlatformTransactionManager.class);
        var status = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(status);
        Instant expiry = NOW.plusSeconds(86400);
        var candidate = new SubscriptionExpiryReminderRepository.Candidate(ID, FARM, expiry);
        when(queries.due(NOW.plusSeconds(7 * 86400), NOW, null, 50)).thenReturn(List.of(candidate));
        when(queries.lockActive(ID, FARM)).thenReturn(List.of(new SubscriptionExpiryReminderRepository.Active(ID, PLAN, expiry, false)));
        when(queries.hasFuturePaidRights(FARM, Timestamp.from(expiry))).thenReturn(false);
        when(queries.hasPendingCancellation(FARM, ID)).thenReturn(true);
        new SubscriptionExpiryReminderService(queries, transactions, emails).scanAt(NOW);
        var order = inOrder(queries, transactions, emails);
        order.verify(queries).due(NOW.plusSeconds(7 * 86400), NOW, null, 50);
        order.verify(transactions).getTransaction(any());
        order.verify(queries).lockFarm(FARM);
        order.verify(queries).lockActive(ID, FARM);
        order.verify(queries).hasFuturePaidRights(FARM, Timestamp.from(expiry));
        order.verify(queries).hasPendingCancellation(FARM, ID);
        order.verify(emails).expiryReminder(FARM, ID, PLAN, expiry, 1, true);
        order.verify(transactions).commit(status);
    }

    @Test void reminderSkipsStaleCandidateWithoutCheckingFutureRightsOrPublishing() {
        var queries = mock(SubscriptionExpiryReminderRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(queries.due(NOW.plusSeconds(7 * 86400), NOW, null, 50))
                .thenReturn(List.of(new SubscriptionExpiryReminderRepository.Candidate(ID, FARM, NOW.plusSeconds(86400))));
        when(queries.lockActive(ID, FARM))
                .thenReturn(List.of(new SubscriptionExpiryReminderRepository.Active(ID, PLAN, NOW.plusSeconds(2 * 86400), false)));
        new SubscriptionExpiryReminderService(queries, transactions, emails).scanAt(NOW);
        verify(queries, never()).hasFuturePaidRights(any(), any());
        verify(queries, never()).hasPendingCancellation(any(), any());
        verifyNoInteractions(emails);
    }

    @Test void changeSamePlanExtensionLocksFarmThenChangeAndMarksBeforeEmailInsideTransaction() {
        var queries = mock(SubscriptionChangeActivationRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transactions = mock(PlatformTransactionManager.class);
        var status = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(status);
        var change = new SubscriptionChangeActivationRepository.Change(ORDER, FARM, PLAN, NOW, NOW.plusSeconds(60), "SCHEDULED");
        when(queries.firstDue(50)).thenReturn(List.of(new SubscriptionChangeActivationRepository.DueChange(ORDER, FARM, NOW)));
        when(queries.findChange(ORDER)).thenReturn(List.of(change));
        when(queries.lockChange(change)).thenReturn(List.of(change));
        when(queries.currentTime()).thenReturn(NOW);
        when(queries.lockActive(FARM)).thenReturn(List.of(new SubscriptionChangeActivationRepository.Active(ID, PLAN, NOW.minusSeconds(60), NOW)));
        new SubscriptionChangeActivationService(queries, transactions, emails).activateDue();
        var order = inOrder(queries, transactions, emails);
        order.verify(queries).firstDue(50);
        order.verify(transactions).getTransaction(any());
        order.verify(queries).setLocalLockTimeout();
        order.verify(queries).findChange(ORDER);
        order.verify(queries).lockFarm(FARM);
        order.verify(queries).lockChange(change);
        order.verify(queries).currentTime();
        order.verify(queries).lockActive(FARM);
        order.verify(queries).extendActive(Timestamp.from(NOW.plusSeconds(60)), ID, null, null);
        order.verify(queries).markApplied(any(Timestamp.class), eq(ORDER));
        order.verify(emails).changeApplied(FARM, ORDER, PLAN, NOW);
        order.verify(transactions).commit(status);
        verify(queries, never()).insertActive(any(), any(), any(), any(), any(), any(), any());
    }

    @Test void cancellationDoesNotEnrollDefaultWhileCheckoutRemainsUnresolved() {
        var queries = mock(SubscriptionCancellationActivationRepository.class);
        var cancellations = mock(SubscriptionCancellationRepository.class);
        var orders = mock(SubscriptionOrderRepository.class);
        var emails = mock(SubscriptionLifecycleEmailPublisher.class);
        var transactions = mock(PlatformTransactionManager.class);
        var status = new SimpleTransactionStatus();
        when(transactions.getTransaction(any())).thenReturn(status);
        Instant expiry = Instant.parse("2020-01-01T00:00:00Z");
        when(cancellations.due(any(Instant.class), isNull(), eq(50)))
                .thenReturn(List.of(new SubscriptionCancellationRepository.Due(ORDER, FARM, expiry)));
        when(cancellations.lock(FARM, ORDER)).thenReturn(Optional.of(new SubscriptionCancellationDto(ORDER, ID, expiry, expiry, "SCHEDULED", null, null)));
        when(queries.lockActive(FARM)).thenReturn(List.of(new SubscriptionCancellationActivationRepository.Active(ID, expiry)));
        when(cancellations.hasUnresolvedCheckout(FARM)).thenReturn(true);
        new SubscriptionCancellationActivationService(queries, cancellations, orders, transactions, emails,
                mock(OwnerFreeAllocationRepository.class)).activateDue();
        var order = inOrder(queries, cancellations, orders, transactions);
        order.verify(transactions).getTransaction(any());
        order.verify(queries).setLocalLockTimeout();
        order.verify(orders).lockFarm(FARM);
        order.verify(cancellations).lock(FARM, ORDER);
        order.verify(queries).lockActive(FARM);
        order.verify(orders).expireLocalOrders(eq(FARM), any(Instant.class));
        order.verify(cancellations).hasUnresolvedCheckout(FARM);
        order.verify(transactions).commit(status);
        verify(queries, never()).lockDefaultPlans();
        verify(queries, never()).expire(any());
        verifyNoInteractions(emails);
    }

    private PendingSettlement settlement(Operation operation, PolicyState state) {
        var offer = new ServicePlanDto(PLAN, "PAID", "Paid", new BigDecimal("100"), "VND", 1, false, List.of(), Map.of(), 1);
        return new PendingSettlement(ID, ORDER, ID, FARM, "VERIFIED_PENDING_APPLY", 100, 100, "VND", "VERIFIED",
                "PAYOS", 123, "link", "reference", operation, PLAN, offer, ID, NOW, state, null);
    }
}
