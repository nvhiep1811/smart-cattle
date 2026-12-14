package com.smartcattle.core_service.domain.subscription.pricing;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Shared fixed-period VND pricing math (monthly / 12-month prepaid).
 * Never derives payment totals from rounded monthly equivalents or floating-point arithmetic.
 */
public final class FixedPlanPricing {
    public static final int MONTHLY_PERIOD = 1;
    public static final int YEARLY_PERIOD = 12;
    public static final long MAX_PRICE_VND = 999_999_999_999L;
    private static final BigDecimal MONTHS_PER_YEAR = BigDecimal.valueOf(YEARLY_PERIOD);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private FixedPlanPricing() {}

    public record PeriodSavings(
            long monthlyPriceVnd,
            long yearlyPriceVnd,
            long twelveMonthRetailVnd,
            long monthlyEquivalentRoundedVnd,
            long yearlySavingsVnd,
            long monthlySavingsRoundedVnd,
            BigDecimal savingsPercentRounded,
            boolean hasSavings,
            boolean payTenMonths,
            boolean warnNoSavings) {}

    public static void validatePriceVnd(long priceVnd) {
        if (priceVnd < 0 || priceVnd > MAX_PRICE_VND) {
            throw new AppException(ErrorCode.INVALID_INPUT, "priceVnd: Must be between 0 and 999,999,999,999 VND");
        }
    }

    public static void validateBillingPeriodMonths(int months) {
        if (months != MONTHLY_PERIOD && months != YEARLY_PERIOD) {
            throw new AppException(ErrorCode.INVALID_INPUT, "billingPeriodMonths: Must be 1 or 12");
        }
    }

    public static PeriodSavings savings(long monthlyPriceVnd, long yearlyPriceVnd) {
        validatePriceVnd(monthlyPriceVnd);
        validatePriceVnd(yearlyPriceVnd);
        long retail = Math.multiplyExact(12L, monthlyPriceVnd);
        long monthlyEq = BigDecimal.valueOf(yearlyPriceVnd)
                .divide(MONTHS_PER_YEAR, 0, RoundingMode.HALF_UP)
                .longValueExact();
        if (monthlyPriceVnd == 0L) {
            return new PeriodSavings(0L, yearlyPriceVnd, 0L, monthlyEq, 0L, 0L, null, false, false, false);
        }
        long yearlySavings = retail - yearlyPriceVnd;
        if (yearlySavings <= 0L) {
            return new PeriodSavings(monthlyPriceVnd, yearlyPriceVnd, retail, monthlyEq, 0L, 0L,
                    null, false, false, true);
        }
        long monthlySavings = BigDecimal.valueOf(yearlySavings)
                .divide(MONTHS_PER_YEAR, 0, RoundingMode.HALF_UP)
                .longValueExact();
        BigDecimal percent = BigDecimal.valueOf(yearlySavings)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(retail), 2, RoundingMode.HALF_UP);
        boolean payTenMonths = yearlyPriceVnd == Math.multiplyExact(10L, monthlyPriceVnd);
        return new PeriodSavings(monthlyPriceVnd, yearlyPriceVnd, retail, monthlyEq,
                yearlySavings, monthlySavings, percent, true, payTenMonths, false);
    }
}
