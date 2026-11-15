package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository.PendingSettlement;
import com.smartcattle.core_service.domain.subscription.repository.SubscriptionEmailRepository;
import com.smartcattle.core_service.integration.email.EmailOutboxService;
import com.smartcattle.core_service.integration.email.EmailProperties;
import com.smartcattle.core_service.integration.email.EmailTemplate;
import com.smartcattle.core_service.integration.email.EmailTemplateRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Locale;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PaymentReceiptEmailPublisher {
    private final SubscriptionEmailRepository repository;
    private final EmailOutboxService outbox;
    private final EmailProperties email;

    @Transactional(propagation = Propagation.MANDATORY)
    public void publish(PendingSettlement settlement) {
        var delivery = repository.receipt(settlement.farmId(), settlement.orderId(), settlement.settlementId());
        // Email is an optional delivery channel, never a prerequisite for applying verified funds.
        if (delivery.recipient() == null || delivery.recipient().isBlank()) return;
        outbox.enqueue("payment-settlement:" + settlement.settlementId(), new EmailTemplateRequest(
                EmailTemplate.PAYMENT_RECEIPT, delivery.recipient(), Locale.forLanguageTag(email.defaultLocale()),
                Map.of("planName", settlement.offer().name(),
                        "amount", Long.toString(settlement.paidAmount()), "currency", settlement.currency(),
                        "reference", settlement.providerReference(), "appliedAt", delivery.appliedAt().toString(),
                        "effectiveAt", delivery.effectiveAt().toString()), Map.of(), null));
    }
}
