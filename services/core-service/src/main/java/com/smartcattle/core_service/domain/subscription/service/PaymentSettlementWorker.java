package com.smartcattle.core_service.domain.subscription.service;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
public class PaymentSettlementWorker {
    private final PaymentRecoveryCoordinator recovery;
    private final Environment environment;

    @Scheduled(fixedDelayString = "${app.payos.settlement-scan-delay:PT10S}",
            initialDelayString = "${app.payos.settlement-scan-delay:PT10S}")
    public void scan() {
        if (environment.getProperty("app.payments.recovery.enabled", Boolean.class, true)) recovery.scanSettlements();
    }
}
