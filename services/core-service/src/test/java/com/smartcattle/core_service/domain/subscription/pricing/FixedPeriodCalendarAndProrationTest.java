package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** T03 (calendar period math) & T04 (exact fixed-period upgrade proration & D3 minimum rejection). */
class FixedPeriodCalendarAndProrationTest {
    private final OwnerPlanChangePricing pricing = new OwnerPlanChangePricing(10_000L);

    @Test
    void t03_calendarPeriodsRespectNonLeapLeapAndUtcBoundaries() {
        // Non-leap Jan 31 + 1m -> Feb 28 (NOT Mar 2 or +30d)
        assertThat(BillingPeriodCalendar.addPeriodUtc(Instant.parse("2025-01-31T10:15:00Z"), 1))
                .isEqualTo(Instant.parse("2025-02-28T10:15:00Z"));
        // Leap Jan 31 + 1m -> Feb 29
        assertThat(BillingPeriodCalendar.addPeriodUtc(Instant.parse("2024-01-31T10:15:00Z"), 1))
                .isEqualTo(Instant.parse("2024-02-29T10:15:00Z"));
        // Leap Feb 29 + 12m -> Feb 28 next year
        assertThat(BillingPeriodCalendar.addPeriodUtc(Instant.parse("2024-02-29T23:59:59Z"), 12))
                .isEqualTo(Instant.parse("2025-02-28T23:59:59Z"));
        // Normal 12m preserves exact UTC midnight boundary
        assertThat(BillingPeriodCalendar.addPeriodUtc(Instant.parse("2026-06-15T00:00:00Z"), 12))
                .isEqualTo(Instant.parse("2027-06-15T00:00:00Z"));
    }

    @Test
    void t04_midpointStandardToProMonthlyIsExactly100000Vnd() {
        Instant start = Instant.parse("2026-06-01T00:00:00Z");
        Instant end = Instant.parse("2026-07-01T00:00:00Z"); // 30 days
        Instant midpoint = Instant.parse("2026-06-16T00:00:00Z"); // 15 days remaining = 50%

        long payable = pricing.fixedUpgradePayable(start, end, 199_000L, 399_000L, midpoint);
        assertThat(payable).isEqualTo(100_000L);
    }

    @Test
    void t04_belowMinimumThresholdRejectsExplicitlyInsteadOfSilentInflation() {
        Instant start = Instant.parse("2026-06-01T00:00:00Z");
        Instant end = Instant.parse("2026-07-01T00:00:00Z");
        Instant nearEnd = Instant.parse("2026-06-30T12:00:00Z"); // 0.5 / 30 * 200_000 = 3,333 VND < 10,000

        assertThatThrownBy(() -> pricing.fixedUpgradePayable(start, end, 199_000L, 399_000L, nearEnd))
                .isInstanceOfSatisfying(AppException.class, e -> {
                    assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("3333").contains("10000");
                });
    }

    @Test
    void t04_yearlyMidpointAndNonPositiveDiffAreHandledCorrectly() {
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        Instant end = Instant.parse("2027-01-01T00:00:00Z"); // 365 days
        Instant midpoint = Instant.parse("2026-07-02T12:00:00Z"); // exact 182.5 days

        // (3_990_000 - 1_990_000) * 0.5 = 1_000_000 VND
        assertThat(pricing.fixedUpgradePayable(start, end, 1_990_000L, 3_990_000L, midpoint))
                .isEqualTo(1_000_000L);

        assertThatThrownBy(() -> pricing.fixedUpgradePayable(start, end, 3_990_000L, 1_990_000L, midpoint))
                .isInstanceOfSatisfying(AppException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SUBSCRIPTION_STATE_CHANGED));
    }
}
