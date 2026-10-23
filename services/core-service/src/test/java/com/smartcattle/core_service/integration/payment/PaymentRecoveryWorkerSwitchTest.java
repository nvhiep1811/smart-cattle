package com.smartcattle.core_service.integration.payment;

import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class PaymentRecoveryWorkerSwitchTest {
    private final PaymentRecoveryCoordinator coordinator = mock(PaymentRecoveryCoordinator.class);
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withBean(PaymentRecoveryCoordinator.class, () -> coordinator)
            .withUserConfiguration(PaymentReconciliationWorker.class, PaymentSettlementWorker.class);

    @Test void disabledProviderNeverCreatesBackgroundWorkers() {
        context.withPropertyValues("app.payos.enabled=false").run(app -> {
            assertThat(app).doesNotHaveBean(PaymentReconciliationWorker.class).doesNotHaveBean(PaymentSettlementWorker.class);
            verifyNoInteractions(coordinator);
        });
    }

    @Test void independentRecoveryKillSwitchStopsBothScans() {
        context.withPropertyValues("app.payos.enabled=true", "app.payments.recovery.enabled=false").run(app -> {
            app.getBean(PaymentReconciliationWorker.class).scan();
            app.getBean(PaymentSettlementWorker.class).scan();
            verifyNoInteractions(coordinator);
        });
    }

    @Test void explicitlyEnabledProviderAndDefaultRecoveryEnableBothBoundedScans() {
        context.withPropertyValues("app.payos.enabled=true").run(app -> {
            app.getBean(PaymentReconciliationWorker.class).scan();
            app.getBean(PaymentSettlementWorker.class).scan();
            verify(coordinator).scanReconciliations();
            verify(coordinator).scanSettlements();
        });
    }
}
