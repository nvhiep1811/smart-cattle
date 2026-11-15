package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Claim;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.CreateLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGateway;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaymentRecoveryCoordinatorTest {
    private final PaymentRecoveryService ledger = mock(PaymentRecoveryService.class);
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @Test void providerFailureDoesNotStarveNextCandidateAndUsesStoredMerchant() {
        var first = candidate();
        var second = candidate();
        when(ledger.candidates(Kind.RECONCILIATION)).thenReturn(List.of(first, second));
        when(ledger.claim(first)).thenReturn(Optional.of(claim(first)));
        when(ledger.claim(second)).thenReturn(Optional.of(claim(second)));
        var calls = new AtomicInteger();
        PaymentGateway stored = mock(PaymentGateway.class);
        when(stored.channel()).thenReturn("stored-merchant");
        var observed = new Observation(123, 10000, "link", "PENDING", 0, 10000, null);
        when(stored.lookup(123, 10000)).thenAnswer(call -> {
            if (calls.incrementAndGet() == 1) throw new IllegalStateException("Provider unavailable");
            return observed;
        });
        PaymentGateway unrelatedDefault = mock(PaymentGateway.class);
        when(unrelatedDefault.channel()).thenReturn("new-default");
        var coordinator = new PaymentRecoveryCoordinator(ledger,
                new PaymentGatewayRegistry(List.of(stored, unrelatedDefault), "new-default"), metrics);

        coordinator.scanReconciliations();

        assertThat(calls.get()).isEqualTo(2);
        verify(ledger).failed(eq(claim(first)), any(String.class));
        verify(ledger).observed(eq(claim(second)), eq(observed), eq(null), eq(List.of()));
        assertThat(metrics.get("smartcattle.payment.recovery").tag("outcome", "deferred").counter().count()).isEqualTo(1);
    }

    @Test void callerTransactionIsRejectedBeforeAnyProviderCall() {
        var coordinator = new PaymentRecoveryCoordinator(ledger, new PaymentGatewayRegistry(List.of(), "none"), metrics);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(coordinator::scanReconciliations).isInstanceOf(IllegalStateException.class);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test void failureToPersistRetryDoesNotAbortRestOfBoundedBatch() {
        var first = candidate(Kind.SETTLEMENT);
        var second = candidate(Kind.SETTLEMENT);
        when(ledger.candidates(Kind.SETTLEMENT)).thenReturn(List.of(first, second));
        when(ledger.claim(first)).thenReturn(Optional.of(claim(first)));
        when(ledger.claim(second)).thenReturn(Optional.of(claim(second)));
        doThrow(new IllegalStateException("Apply failed")).when(ledger).settle(claim(first));
        doThrow(new IllegalStateException("Database unavailable")).when(ledger).failed(eq(claim(first)), any());
        var coordinator = new PaymentRecoveryCoordinator(ledger, new PaymentGatewayRegistry(List.of(), "none"), metrics);

        coordinator.scanSettlements();

        verify(ledger).settle(claim(second));
        assertThat(metrics.get("smartcattle.payment.recovery").tag("outcome", "journal_failure").counter().count()).isEqualTo(1);
    }

    private Candidate candidate() { return candidate(Kind.RECONCILIATION); }
    private Candidate candidate(Kind kind) {
        return new Candidate(kind, UUID.randomUUID(), UUID.randomUUID(), kind == Kind.SETTLEMENT ? UUID.randomUUID() : null);
    }
    private Claim claim(Candidate candidate) {
        UUID token = candidate.orderId();
        var request = new CreateLink(123, 10000, "SMARTCATT", URI.create("https://example.test/cancel"),
                URI.create("https://example.test/return"), Instant.parse("2026-12-01T00:00:00Z"));
        return new Claim(candidate, token, 1, new Ticket(candidate.farmId(), candidate.orderId(), token,
                "stored-merchant", false, "PENDING", request, null, null));
    }
}
