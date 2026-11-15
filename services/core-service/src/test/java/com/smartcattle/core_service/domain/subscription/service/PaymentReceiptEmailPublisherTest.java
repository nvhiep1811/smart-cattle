package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.dto.ServicePlanDto;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository.ReceiptDelivery;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PaymentReceiptEmailPublisherTest {
    @ParameterizedTest @NullAndEmptySource
    void anOptionalMissingMailboxDoesNotAbortPaymentApplication(String address) {
        var repository = mock(SubscriptionEmailRepository.class);
        var outbox = mock(EmailOutboxService.class);
        var properties = mock(EmailProperties.class);
        var settlement = settlement();
        when(properties.defaultLocale()).thenReturn("vi");
        when(repository.receipt(settlement.farmId(), settlement.orderId(), settlement.settlementId()))
                .thenReturn(new ReceiptDelivery(address, Instant.now(), Instant.now()));
        var publisher = new PaymentReceiptEmailPublisher(repository, outbox, properties);

        assertThatCode(() -> publisher.publish(settlement)).doesNotThrowAnyException();
        verifyNoInteractions(outbox, properties);
    }

    @Test void anExistingMailboxRetainsTheSettlementIdempotencyKeyAndSnapshots() {
        var repository = mock(SubscriptionEmailRepository.class);
        var outbox = mock(EmailOutboxService.class);
        var properties = mock(EmailProperties.class);
        var settlement = settlement();
        var applied = Instant.parse("2026-11-13T00:00:00Z");
        var effective = applied.plusSeconds(3600);
        when(repository.receipt(settlement.farmId(), settlement.orderId(), settlement.settlementId()))
                .thenReturn(new ReceiptDelivery("receipt@example.test", applied, effective));
        when(properties.defaultLocale()).thenReturn("vi");

        new PaymentReceiptEmailPublisher(repository, outbox, properties).publish(settlement);

        var request = ArgumentCaptor.forClass(EmailTemplateRequest.class);
        verify(outbox).enqueue(eq("payment-settlement:" + settlement.settlementId()), request.capture());
        assertThat(request.getValue().recipient()).isEqualTo("receipt@example.test");
        assertThat(request.getValue().variables()).containsEntry("planName", "Purchased plan")
                .containsEntry("amount", "10000").containsEntry("appliedAt", applied.toString())
                .containsEntry("effectiveAt", effective.toString());
    }

    private PendingSettlement settlement() {
        var settlement = mock(PendingSettlement.class);
        when(settlement.farmId()).thenReturn(UUID.randomUUID());
        when(settlement.orderId()).thenReturn(UUID.randomUUID());
        when(settlement.settlementId()).thenReturn(UUID.randomUUID());
        var offer = mock(ServicePlanDto.class);
        when(offer.name()).thenReturn("Purchased plan");
        when(settlement.offer()).thenReturn(offer);
        when(settlement.currency()).thenReturn("VND");
        when(settlement.paidAmount()).thenReturn(10000L);
        when(settlement.providerReference()).thenReturn("synthetic-transfer");
        return settlement;
    }
}
