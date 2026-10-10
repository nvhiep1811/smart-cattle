package com.smartcattle.core_service.domain.operations.fcr;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FcrServiceTransactionTest {
    @Test
    void operationalEvaluationAlsoUsesReadOnlyRepeatableRead() throws Exception {
        Method method = FcrService.class.getMethod("evaluateOperational", UUID.class, UUID.class,
                LocalDateTime.class, LocalDateTime.class);
        Transactional transaction = method.getAnnotation(Transactional.class);
        assertThat(transaction).isNotNull();
        assertThat(transaction.isolation()).isEqualTo(Isolation.REPEATABLE_READ);
        assertThat(transaction.readOnly()).isTrue();
    }

    @Test
    void evaluateUsesRepeatableReadForMultiQueryHistoricalReport() throws Exception {
        Method method = FcrService.class.getMethod("evaluate", UUID.class, UUID.class,
            LocalDateTime.class, LocalDateTime.class);
        Transactional transaction = method.getAnnotation(Transactional.class);

        assertThat(transaction).isNotNull();
        assertThat(transaction.isolation()).isEqualTo(Isolation.REPEATABLE_READ);
        assertThat(transaction.readOnly()).isTrue();
    }
}
