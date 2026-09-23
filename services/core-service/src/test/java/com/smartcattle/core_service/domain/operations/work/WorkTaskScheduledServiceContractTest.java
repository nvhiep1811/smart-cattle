package com.smartcattle.core_service.domain.operations.work;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class WorkTaskScheduledServiceContractTest {
    @Test
    void transactionalMaterializationIsOwnedByASeparateServiceBoundary() throws Exception {
        Class<?> type = Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTaskMaterializationService");
        Method method = type.getMethod("materializeFarmWindow", UUID.class,
            LocalDate.class, LocalDate.class);
        Transactional transaction = method.getAnnotation(Transactional.class);

        assertThat(transaction).isNotNull();
        assertThat(transaction.isolation()).isEqualTo(Isolation.DEFAULT);
    }
}
