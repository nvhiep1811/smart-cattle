package com.smartcattle.core_service.domain.subscription.service;

import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@Slf4j
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
public class PaymentSettlementWorker {
    private final PaymentSettlementRepository payments;
    private final PaymentSettlementService settlements;

    @Scheduled(fixedDelayString = "${app.payos.settlement-scan-delay:PT10S}",
            initialDelayString = "${app.payos.settlement-scan-delay:PT10S}")
    public void scan() {
        for (var eventId : payments.pendingEventIds()) {
            try {
                settlements.apply(eventId);
            } catch (RuntimeException failure) {
                log.warn("Payment entitlement application deferred for event {}", eventId, failure);
                settlements.markRetryable(eventId, "Entitlement application deferred for retry");
            }
        }
    }
}
