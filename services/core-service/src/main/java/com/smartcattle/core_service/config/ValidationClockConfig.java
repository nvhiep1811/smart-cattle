package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.ZoneOffset;
import org.springframework.boot.validation.autoconfigure.ValidationConfigurationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Event times arrive as local business time without an offset, so @Past / @PastOrPresent must compare them with
 * "now" in the business zone, not in whatever zone the server runs (containers run in UTC). The validator reads
 * the same business now() as the services, so a fixed or overridden business clock also moves validation.
 * Only local types (LocalDate, LocalDateTime) carry these constraints; an Instant field would be shifted by the zone.
 */
@Configuration
public class ValidationClockConfig {
    @Bean
    ValidationConfigurationCustomizer businessClockValidation(OperationsClock clock) {
        // LocalDateTime.now(fixed UTC clock at businessNow as UTC) == businessNow; LocalDate likewise.
        return configuration -> configuration.clockProvider(
                () -> Clock.fixed(clock.now().toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
    }
}
