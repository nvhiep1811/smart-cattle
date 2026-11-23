package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import jakarta.validation.Configuration;
import jakarta.validation.Validation;
import jakarta.validation.constraints.PastOrPresent;
import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ValidationClockConfigTest {
    record Reading(@PastOrPresent LocalDateTime measuredAt) { }

    @Test
    void pastOrPresentFollowsTheBusinessClockAfterTheFirstValidation() {
        // Hibernate Validator initialises a constraint once and keeps its clock, so "now" must keep moving.
        var clock = mock(OperationsClock.class);
        LocalDateTime boot = LocalDateTime.parse("2026-11-07T11:44:37");
        when(clock.now()).thenReturn(boot, boot.plusMinutes(3));
        Configuration<?> configuration = Validation.byDefaultProvider().configure();
        new ValidationClockConfig().businessClockValidation(clock).customize(configuration);
        try (var factory = configuration.buildValidatorFactory()) {
            var validator = factory.getValidator();
            assertThat(validator.validate(new Reading(boot.minusMinutes(1)))).isEmpty();
            assertThat(validator.validate(new Reading(LocalDateTime.parse("2026-11-07T11:47:00")))).isEmpty();
            assertThat(validator.validate(new Reading(boot.plusMinutes(4)))).hasSize(1);
        }
    }
}
