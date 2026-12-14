package com.smartcattle.core_service.domain.subscription.pricing;

import java.time.Instant;
import java.time.ZoneOffset;

/** Calendar-accurate UTC billing period end computation (half-open [start, end), never fixed 30/365 days). */
public final class BillingPeriodCalendar {
    private BillingPeriodCalendar() {}

    public static Instant addPeriodUtc(Instant start, int billingPeriodMonths) {
        if (start == null) {
            throw new IllegalArgumentException("start must not be null");
        }
        FixedPlanPricing.validateBillingPeriodMonths(billingPeriodMonths);
        return start.atOffset(ZoneOffset.UTC).plusMonths(billingPeriodMonths).toInstant();
    }
}
