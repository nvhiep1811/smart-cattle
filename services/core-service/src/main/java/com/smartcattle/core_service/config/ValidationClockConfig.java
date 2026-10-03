package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Event times arrive as local business time without an offset, so @Past / @PastOrPresent must compare them with
 * "now" in the business zone, not in whatever zone the server runs (containers run in UTC).
 */
@Configuration
public class ValidationClockConfig {
    @Bean
    ValidationConfigurationCustomizer businessClockValidation(OperationsClock clock) {
        return configuration -> configuration.clockProvider(clock::clock);
    }
}
