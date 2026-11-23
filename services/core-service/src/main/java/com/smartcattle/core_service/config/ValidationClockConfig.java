package com.smartcattle.core_service.config;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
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
        // Hibernate Validator keeps the clock of a constraint it initialised once, so it must be a live clock:
        // a fixed one would freeze "now" at the first validation after start-up.
        return configuration -> configuration.clockProvider(() -> new BusinessNow(clock, ZoneOffset.UTC));
    }

    /** Reads business now() on every tick, shown in UTC so LocalDateTime.now(this) == businessNow. */
    private static final class BusinessNow extends Clock {
        private final OperationsClock clock;
        private final ZoneId zone;

        BusinessNow(OperationsClock clock, ZoneId zone) {
            this.clock = clock;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new BusinessNow(clock, zone);
        }

        @Override
        public Instant instant() {
            return clock.now().toInstant(ZoneOffset.UTC);
        }
    }
}
