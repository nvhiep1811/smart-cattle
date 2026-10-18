package com.smartcattle.core_service.domain.subscription.service;

import tools.jackson.databind.JsonNode;
import com.smartcattle.core_service.config.properties.PayOsProperties;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.integration.payment.PayOsWebhookVerifier;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
public class PayOsWebhookService {
    private final PayOsProperties properties;
    private final PayOsWebhookVerifier verifier;
    private final PaymentSettlementService settlements;

    public PaymentSettlementDto receive(JsonNode payload) {
        return settlements.accept(properties.channel(), PayOsPaymentEvidence.webhook(verifier.verify(payload)));
    }
}
