package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryCoordinator;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.payos.enabled", havingValue = "true")
public class PaymentReconciliationWorker {
    private final PaymentRecoveryCoordinator recovery;
    private final Environment environment;

    @Scheduled(fixedDelayString = "${app.payments.recovery.reconciliation-scan-delay:PT30S}",
            initialDelayString = "${app.payments.recovery.reconciliation-scan-delay:PT30S}")
    public void scan() {
        if (environment.getProperty("app.payments.recovery.enabled", Boolean.class, true)) recovery.scanReconciliations();
    }
}
