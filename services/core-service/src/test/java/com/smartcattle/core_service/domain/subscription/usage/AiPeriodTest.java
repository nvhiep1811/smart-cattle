package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiPeriod;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AiPeriodTest {
    @Test void leapFebruaryUsesUtcCalendarNotThirtyDays() {
        var period = AiPeriod.at(Instant.parse("2028-02-29T23:59:59.999Z"));
        assertThat(period.start()).isEqualTo(Instant.parse("2028-02-01T00:00:00Z"));
        assertThat(period.end()).isEqualTo(Instant.parse("2028-03-01T00:00:00Z"));
        assertThat(AiPeriod.at(period.end()).start()).isEqualTo(period.end());
    }

    @Test void decemberCrossesTheYearAtTheExactHalfOpenBoundary() {
        var period = AiPeriod.at(Instant.parse("2026-12-31T23:59:59Z"));
        assertThat(period.end()).isEqualTo(Instant.parse("2027-01-01T00:00:00Z"));
        assertThat(AiPeriod.at(period.end()).end()).isEqualTo(Instant.parse("2027-02-01T00:00:00Z"));
    }

    @Test void remainingNeverOverflowsOrReportsNegativeAllowance() {
        assertThat(AiUsageDtos.remaining(Long.MAX_VALUE, Long.MAX_VALUE - 1, Long.MAX_VALUE)).isZero();
        assertThat(AiUsageDtos.remaining(Long.MAX_VALUE, 2, 3)).isEqualTo(Long.MAX_VALUE - 5);
        assertThat(AiUsageDtos.remaining(0L, 0, 1)).isZero();
        assertThat(AiUsageDtos.remaining(null, 3, 2)).isNull();
    }
}
