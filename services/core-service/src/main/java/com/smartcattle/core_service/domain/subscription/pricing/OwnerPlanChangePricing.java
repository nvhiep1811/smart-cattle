package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class OwnerPlanChangePricing {
    private final UpgradeProration proration = new UpgradeProration();
    private final long minimumVnd;

    public OwnerPlanChangePricing(@Value("${app.subscription.upgrade.owner-minimum-vnd:10000}") long minimumVnd) {
        if (minimumVnd < 1 || minimumVnd > 999_999_999_999L) {
            throw new IllegalArgumentException("Invalid minimum amount for an owner upgrade");
        }
        this.minimumVnd = minimumVnd;
    }

    public long minimumVnd() {
        return minimumVnd;
    }

    public long payable(UUID term, Instant end, long annualDifference, Instant at) {
        var segment = new UpgradeProration.PaidSegment(term, end.minus(365, ChronoUnit.DAYS), end, annualDifference);
        return Math.max(minimumVnd, proration.unusedValue(List.of(segment), at));
    }

    /**
     * Exact fixed-period mid-term upgrade proration using actual [termStart, termEnd) duration (D3).
     * Never silently inflates below minimumVnd: rejects with an explicit explanation instead.
     */
    public long fixedUpgradePayable(
            Instant termStart,
            Instant termEnd,
            long currentFullPeriodPriceVnd,
            long targetFullPeriodPriceVnd,
            Instant at) {
        if (termStart == null || termEnd == null || at == null || !termStart.isBefore(termEnd)) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid billing term interval for upgrade proration");
        }
        if (!at.isBefore(termEnd)) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An upgrade requires a paid term with time remaining");
        }
        long diff = targetFullPeriodPriceVnd - currentFullPeriodPriceVnd;
        if (diff <= 0) {
            throw new AppException(ErrorCode.SUBSCRIPTION_STATE_CHANGED, "An upgrade requires a higher full-period plan price");
        }
        Instant effectiveNow = at.isBefore(termStart) ? termStart : at;
        Duration total = Duration.between(termStart, termEnd);
        Duration remaining = Duration.between(effectiveNow, termEnd);
        BigDecimal totalNanos = durationNanos(total);
        BigDecimal remainingNanos = durationNanos(remaining);
        long rawPayable = BigDecimal.valueOf(diff)
                .multiply(remainingNanos)
                .divide(totalNanos, 0, RoundingMode.HALF_UP)
                .longValueExact();
        if (rawPayable < minimumVnd) {
            throw new AppException(ErrorCode.INVALID_INPUT,
                    "upgrade: Prorated difference (" + rawPayable + " VND) is below the minimum payment threshold ("
                            + minimumVnd + " VND); schedule a change for renewal instead");
        }
        return rawPayable;
    }

    private static BigDecimal durationNanos(Duration duration) {
        return BigDecimal.valueOf(duration.getSeconds())
                .multiply(BigDecimal.valueOf(1_000_000_000L))
                .add(BigDecimal.valueOf(duration.getNano()));
    }
}
