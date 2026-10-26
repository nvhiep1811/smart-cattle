package com.smartcattle.core_service.architecture;

import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.repository.PaymentDispatchRepository;
import com.smartcattle.core_service.domain.subscription.repository.PaymentSettlementRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentCheckoutService;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PaymentBoundaryArchitectureTest {
    @Test void orchestrationAndPersistedContractsDoNotRequireProviderTransportClasses() {
        for (Class<?> boundary : List.of(Ticket.class, PaymentCheckoutService.class, PaymentDispatchService.class,
                PaymentDispatchCoordinator.class, PaymentReconciliationCoordinator.class,
                PaymentSettlementService.class, PaymentDispatchRepository.class, PaymentSettlementRepository.class)) {
            var fieldTypes = Arrays.stream(boundary.getDeclaredFields()).map(field -> field.getType().getName()).toList();
            assertThat(fieldTypes).as(boundary.getSimpleName()).noneMatch(this::providerType);
            for (var method : boundary.getDeclaredMethods()) {
                assertThat(method.getReturnType().getName()).doesNotStartWith("com.smartcattle.core_service.integration.payment.");
                assertThat(Arrays.stream(method.getParameterTypes()).map(Class::getName).toList())
                        .as(boundary.getSimpleName() + "." + method.getName()).noneMatch(this::providerType);
            }
        }
    }
    private boolean providerType(String name) { return name.startsWith("com.smartcattle.core_service.integration.payment."); }
}
