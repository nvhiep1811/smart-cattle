package com.smartcattle.core_service.domain.subscription.pricing;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PlanFormulaTest {
    private static final PlanFormula BASIC = new PlanFormula(
            0, 10_000, 50, 2, 1, 1, true, 0, 1, true, 0, 0.4, false, false, 50);
    private static final PlanFormula STANDARD = new PlanFormula(
            490_000, 15_000, 0, 3, 1, 3, true, 0, 1.5, true, 0, 1, true, true, 50);
    private static final PlanFormula PROFESSIONAL = new PlanFormula(
            990_000, 25_000, 0, 2, 2, 10, true, 0, 4, true, 0, 2.5, true, true, 50);

    @ParameterizedTest(name = "{0}")
    @MethodSource("contractExamples")
    void quotesMatchTheSharedContract(String name, PlanFormula formula, PlanQuote expected) {
        assertThat(formula.quote(expected.cows())).isEqualTo(expected);
    }

    private static Stream<Arguments> contractExamples() {
        return Stream.of(
                Arguments.of("Basic, 50 cows", BASIC, new PlanQuote(50, 0, 3, 1, 50L, 20L, false, false)),
                Arguments.of("Basic, 200 cows", BASIC,
                        new PlanQuote(200, 1_500_000, 6, 1, 200L, 80L, false, false)),
                Arguments.of("Standard, 200 cows", STANDARD,
                        new PlanQuote(200, 3_490_000, 7, 3, 300L, 200L, true, true)),
                Arguments.of("Standard, 250 cows", STANDARD,
                        new PlanQuote(250, 4_240_000, 8, 3, 375L, 250L, true, true)),
                Arguments.of("Professional, 200 cows", PROFESSIONAL,
                        new PlanQuote(200, 5_990_000, 10, 10, 800L, 500L, true, true)));
    }

    @Test
    void quoteRoundsImagesHalfUpAndKeepsTheFiftyCowStaffStep() {
        var formula = new PlanFormula(
                490_000, 15_000, 0, 3, 1, 3, true, 0, 1.5, true, 0, 1, true, true, 25);

        assertThat(formula.quote(125).aiVisionMonthly()).isEqualTo(188L);
        assertThat(formula.quote(125).staffSeats()).isEqualTo(5);
    }

    @Test
    void quoteRoundsAssistantAllowanceHalfUp() {
        var formula = new PlanFormula(
                990_000, 25_000, 0, 2, 2, 10, true, 0, 4, true, 0, 2.5, true, true, 25);

        assertThat(formula.quote(125).aiAgentMonthly()).isEqualTo(313L);
    }

    @Test
    void acceptsAnyPositiveHerdWithinTheFreeAllowance() {
        assertThat(BASIC.quote(49).priceVnd()).isZero();
    }

    @Test
    void disabledAiFeaturesHaveNullAllowances() {
        var formula = new PlanFormula(
                0, 10_000, 50, 2, 1, 1, false, 0, 1, false, 0, 0.4, false, false, 50);

        assertThat(formula.quote(50).aiVisionMonthly()).isNull();
        assertThat(formula.quote(50).aiAgentMonthly()).isNull();
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 51, 125})
    void rejectsNonpositiveHerdsAndOffStepPaidHerds(int cows) {
        assertThatThrownBy(() -> BASIC.quote(cows)).isInstanceOfSatisfying(AppException.class,
                exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }
}
