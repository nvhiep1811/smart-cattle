package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.domain.subscription.upgrade.UpgradeProration;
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

    public long payable(UUID term, Instant end, long annualDifference, Instant at) {
        var segment = new UpgradeProration.PaidSegment(term, end.minus(365, ChronoUnit.DAYS), end, annualDifference);
        return Math.max(minimumVnd, proration.unusedValue(List.of(segment), at));
    }
}
