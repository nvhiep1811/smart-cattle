package com.smartcattle.core_service.domain.subscription.service;

import tools.jackson.databind.JsonNode;
import com.smartcattle.core_service.config.properties.PayOsProperties;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.integration.payment.PayOsWebhookVerifier;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
public class PayOsWebhookService {
    private final PayOsProperties properties;
    private final PayOsWebhookVerifier verifier;
    private final PaymentSettlementService settlements;

    public PaymentSettlementDto receive(JsonNode payload) {
        PaymentSettlementDto accepted = settlements.accept(properties.channel(),
                PayOsPaymentEvidence.webhook(verifier.verify(payload)));
        if ("VERIFIED".equals(accepted.state()) && accepted.eventId() != null) {
            try {
                return settlements.apply(accepted.eventId());
            } catch (RuntimeException failure) {
                // Keep the committed verified settlement for PaymentSettlementWorker retry; still return 200 to payOS.
                log.warn("Immediate payment settlement apply deferred for event {} ({})",
                        accepted.eventId(), failure.getClass().getSimpleName());
            }
        }
        return accepted;
    }
}
