package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UpgradeProrationTest {
    private final UpgradeProration calculator = new UpgradeProration();
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-31T00:00:00Z");
    private static final Instant HALF = Instant.parse("2026-01-16T00:00:00Z");

    @Test void unusedCurrentServiceIsCreditedNotItsAlreadyConsumedValue() {
        assertThat(calculator.unusedValue(List.of(segment(START, END, 100_000)), HALF)).isEqualTo(50_000);
    }

    @Test void futureRenewalsAndChangesRetainTheirFullRecognizedValue() {
        var segments = List.of(segment(END, END.plusSeconds(86400 * 30), 200_000),
                segment(START, END, 100_000));
        assertThat(calculator.unusedValue(segments, HALF)).isEqualTo(250_000);
    }

    @Test void expiredCoverageDoesNotBecomeNewCredit() {
        assertThat(calculator.unusedValue(List.of(segment(START, END, 100_000)), END)).isZero();
        assertThat(calculator.unusedValue(List.of(segment(START, END, 100_000)), END.plusSeconds(1))).isZero();
    }

    @Test void serviceAtOrBeforeItsStartHasItsFullValue() {
        var segment = segment(START, END, 100_000);
        assertThat(calculator.unusedValue(List.of(segment), START)).isEqualTo(100_000);
        assertThat(calculator.unusedValue(List.of(segment), START.minusSeconds(1))).isEqualTo(100_000);
    }

    @Test void calendarJanuaryIsNotAssumedToBeThirtyDays() {
        var february = Instant.parse("2026-02-01T00:00:00Z");
        var january17 = Instant.parse("2026-01-17T00:00:00Z");
        assertThat(calculator.unusedValue(List.of(segment(START, february, 3_100)), january17)).isEqualTo(1_500);
    }

    @Test void leapFebruaryUsesTwentyNineActualDays() {
        var start = Instant.parse("2028-02-01T00:00:00Z");
        var end = Instant.parse("2028-03-01T00:00:00Z");
        assertThat(calculator.unusedValue(List.of(segment(start, end, 2_900)),
                Instant.parse("2028-02-15T00:00:00Z"))).isEqualTo(1_500);
    }

    @Test void aDstDayUsesElapsedTimeNotAnAssumedTwentyFourHours() {
        var start = Instant.parse("2026-03-08T05:00:00Z");
        var end = Instant.parse("2026-03-09T04:00:00Z");
        assertThat(calculator.unusedValue(List.of(segment(start, end, 2_300)),
                start.plusSeconds(3600))).isEqualTo(2_200);
    }

    @Test void roundsHalfVndUpOnlyAtTheAggregateBoundary() {
        assertThat(calculator.unusedValue(List.of(segment(START, END, 1)), HALF)).isEqualTo(1);
        assertThat(calculator.unusedValue(List.of(segment(START, END, 1)), HALF.plusSeconds(1))).isZero();
    }

    @Test void preservesSubsecondTimeWithoutDoubleRounding() {
        assertThat(calculator.unusedValue(List.of(segment(START, START.plusNanos(3), 100)),
                START.plusNanos(1))).isEqualTo(67);
    }

    @Test void zeroBasisAndEmptyCoverageDoNotInventCredit() {
        assertThat(calculator.unusedValue(List.of(segment(START, END, 0)), HALF)).isZero();
        assertThat(calculator.unusedValue(List.of(), HALF)).isZero();
    }

    @Test void doesNotConvertTheSameSourceTwice() {
        var one = segment(START, END, 100_000);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(one, one), HALF))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void overlappingMonetarySegmentsAreRejectedInsteadOfOverCrediting() {
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(START, END, 100),
                segment(HALF, END.plusSeconds(86400), 200)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void invalidInputsCannotProduceAQuote() {
        assertThatThrownBy(() -> calculator.unusedValue(null, HALF)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(Arrays.asList((UpgradeProration.PaidSegment) null), HALF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(END, START, 1)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(START, START, 1)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(START, END, -1)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(new UpgradeProration.PaidSegment(null, START, END, 1)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(null, END, 1)), HALF))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsOverflowRatherThanWrappingIntoFreeOrNegativeService() {
        assertThatThrownBy(() -> calculator.unusedValue(List.of(segment(START, END, Long.MAX_VALUE),
                segment(END, END.plusSeconds(1), 1)), START)).isInstanceOf(ArithmeticException.class);
        assertThatThrownBy(() -> calculator.allocate(1, Long.MAX_VALUE, 1)).isInstanceOf(ArithmeticException.class);
    }

    @Test void longPeriodsDoNotOverflowNanosecondConversion() {
        assertThat(calculator.unusedValue(List.of(segment(Instant.parse("1000-01-01T00:00:00Z"),
                Instant.parse("3000-01-01T00:00:00Z"), 100)), Instant.parse("2000-01-01T00:00:00Z")))
                .isEqualTo(50);
    }

    @Test void samePeriodUpgradeConsumesCurrentCreditAndChargesOnlyTheDifference() {
        var result = calculator.allocate(100_000, 50_000, 0);
        assertThat(result.totalCredit()).isEqualTo(50_000);
        assertThat(result.appliedCredit()).isEqualTo(50_000);
        assertThat(result.cashDue()).isEqualTo(50_000);
        assertThat(result.remainingCredit()).isZero();
    }

    @Test void prepaidFutureValueCanFundANewTermAndLeaveSurplus() {
        var result = calculator.allocate(200_000, 250_000, 20_000);
        assertThat(result.totalCredit()).isEqualTo(270_000);
        assertThat(result.appliedCredit()).isEqualTo(200_000);
        assertThat(result.cashDue()).isZero();
        assertThat(result.remainingCredit()).isEqualTo(70_000);
    }

    @Test void exactCreditPaymentDoesNotFabricateOneVndCheckout() {
        assertThat(calculator.allocate(100, 80, 20).cashDue()).isZero();
        assertThat(calculator.allocate(0, 0, 0).cashDue()).isZero();
        assertThat(calculator.allocate(0, 10, 20).remainingCredit()).isEqualTo(30);
    }

    @Test void negativeAmountsAreRejectedNotNormalizedAway() {
        assertThatThrownBy(() -> calculator.allocate(-1, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.allocate(0, -1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.allocate(0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static UpgradeProration.PaidSegment segment(Instant start, Instant end, long amount) {
        return new UpgradeProration.PaidSegment(UUID.randomUUID(), start, end, amount);
    }
}
