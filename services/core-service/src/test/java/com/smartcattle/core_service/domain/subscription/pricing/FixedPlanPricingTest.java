package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T01 & T02 pure domain pricing calculations: fixed monthly/yearly VND pricing independent of herd size,
 * exact HALF_UP display rounding, zero-safe Free math, and Y >= 12M no-savings warning.
 */
class FixedPlanPricingTest {

    @Test
    void standardPlanMatchesTargetTableExactly() {
        var savings = FixedPlanPricing.savings(199_000L, 1_990_000L);
        assertThat(savings.monthlyPriceVnd()).isEqualTo(199_000L);
        assertThat(savings.yearlyPriceVnd()).isEqualTo(1_990_000L);
        assertThat(savings.twelveMonthRetailVnd()).isEqualTo(2_388_000L);
        assertThat(savings.monthlyEquivalentRoundedVnd()).isEqualTo(165_833L);
        assertThat(savings.yearlySavingsVnd()).isEqualTo(398_000L);
        assertThat(savings.monthlySavingsRoundedVnd()).isEqualTo(33_167L);
        assertThat(savings.savingsPercentRounded()).isEqualByComparingTo(new BigDecimal("16.67"));
        assertThat(savings.hasSavings()).isTrue();
        assertThat(savings.payTenMonths()).isTrue();
        assertThat(savings.warnNoSavings()).isFalse();
    }

    @Test
    void professionalPlanMatchesTargetTableExactly() {
        var savings = FixedPlanPricing.savings(399_000L, 3_990_000L);
        assertThat(savings.twelveMonthRetailVnd()).isEqualTo(4_788_000L);
        assertThat(savings.monthlyEquivalentRoundedVnd()).isEqualTo(332_500L);
        assertThat(savings.yearlySavingsVnd()).isEqualTo(798_000L);
        assertThat(savings.monthlySavingsRoundedVnd()).isEqualTo(66_500L);
        assertThat(savings.savingsPercentRounded()).isEqualByComparingTo(new BigDecimal("16.67"));
        assertThat(savings.hasSavings()).isTrue();
        assertThat(savings.payTenMonths()).isTrue();
        assertThat(savings.warnNoSavings()).isFalse();
    }

    @Test
    void freePlanNeverDividesByZeroOrShowsSavingsBadge() {
        var savings = FixedPlanPricing.savings(0L, 0L);
        assertThat(savings.twelveMonthRetailVnd()).isZero();
        assertThat(savings.monthlyEquivalentRoundedVnd()).isZero();
        assertThat(savings.yearlySavingsVnd()).isZero();
        assertThat(savings.monthlySavingsRoundedVnd()).isZero();
        assertThat(savings.savingsPercentRounded()).isNull();
        assertThat(savings.hasSavings()).isFalse();
        assertThat(savings.payTenMonths()).isFalse();
        assertThat(savings.warnNoSavings()).isFalse();
    }

    @Test
    void yearlyNotCheaperThanTwelveMonthlyHidesSavingsAndWarnsAdmin() {
        var equal = FixedPlanPricing.savings(200_000L, 2_400_000L);
        assertThat(equal.hasSavings()).isFalse();
        assertThat(equal.savingsPercentRounded()).isNull();
        assertThat(equal.payTenMonths()).isFalse();
        assertThat(equal.warnNoSavings()).isTrue();

        var moreExpensive = FixedPlanPricing.savings(200_000L, 2_500_000L);
        assertThat(moreExpensive.hasSavings()).isFalse();
        assertThat(moreExpensive.savingsPercentRounded()).isNull();
        assertThat(moreExpensive.warnNoSavings()).isTrue();
    }

    @Test
    void payTenMonthsLabelRequiresExactTenTimesMonthly() {
        var customDiscount = FixedPlanPricing.savings(199_000L, 1_900_000L);
        assertThat(customDiscount.hasSavings()).isTrue();
        assertThat(customDiscount.payTenMonths()).isFalse();
        assertThat(customDiscount.warnNoSavings()).isFalse();
        assertThat(customDiscount.yearlySavingsVnd()).isEqualTo(488_000L);
    }

    @Test
    void rejectsNegativeOrOutOfRangePrices() {
        assertThatThrownBy(() -> FixedPlanPricing.validatePriceVnd(-1L))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> FixedPlanPricing.validatePriceVnd(1_000_000_000_000L))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void fixedPolicyConvertsToSchemaVersion4WithIndependentQuotasAndCapabilities() {
        var freePolicy = new FixedPlanPolicy(true, 20L, true, 10L, 5, false, false, false).toEntitlementPolicy();
        assertThat(freePolicy.schemaVersion()).isEqualTo(4);
        assertThat(freePolicy.capabilities()).containsExactlyInAnyOrder(Capability.AI_VISION, Capability.AI_AGENT);
        assertThat(freePolicy.limits().aiVisionWindowLimit()).isEqualTo(20L);
        assertThat(freePolicy.limits().aiAgentWindowLimit()).isEqualTo(10L);
        assertThat(freePolicy.limits().aiWindowHours()).isEqualTo(5);
        assertThat(freePolicy.limits().activeCattle()).isNull();
        assertThat(freePolicy.limits().workerSeats()).isNull();
        assertThat(freePolicy.limits().farms()).isNull();

        var proPolicy = new FixedPlanPolicy(true, 1_000L, true, 200L, 5, true, true, true).toEntitlementPolicy();
        assertThat(proPolicy.capabilities()).containsExactlyInAnyOrder(
                Capability.AI_VISION, Capability.AI_AGENT,
                Capability.FCR_REPORT, Capability.LOT_PROFIT, Capability.SUPPORT_PRIORITY);
    }

    @Test
    void fixedPolicyRejectsInvalidWindowHoursOrNonZeroDisabledQuota() {
        assertThatThrownBy(() -> new FixedPlanPolicy(true, 20L, true, 10L, 0, false, false, false).toEntitlementPolicy())
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> new FixedPlanPolicy(false, 20L, true, 10L, 5, false, false, false).toEntitlementPolicy())
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> new FixedPlanPolicy(true, 20L, false, 10L, 5, false, false, false).toEntitlementPolicy())
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
