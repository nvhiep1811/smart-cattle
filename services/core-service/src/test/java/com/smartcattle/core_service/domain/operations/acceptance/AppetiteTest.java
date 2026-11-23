package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.acceptance.Appetite.Day;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A lot's ration follows how its trough looks: three days of every meal eaten up add a bag, three of leftovers take one off. */
class AppetiteTest {
    static Day day(int d, boolean left, boolean empty) {
        return new Day(LocalDate.of(2026, 11, d), left, empty);
    }

    @Test
    void threeDaysEmptyAddABag() {
        assertThat(Appetite.change(List.of(day(10, false, true), day(11, false, true), day(12, false, true)))).isEqualTo(1);
    }

    @Test
    void threeDaysOfLeftoversTakeABagOff() {
        assertThat(Appetite.change(List.of(day(10, true, false), day(11, true, false), day(12, true, false)))).isEqualTo(-1);
    }

    @Test
    void fewerDaysOrAMixedDayChangeNothing() {
        assertThat(Appetite.change(List.of(day(11, false, true), day(12, false, true)))).isZero();
        // A day with a meal left over and one eaten up breaks the run.
        assertThat(Appetite.change(List.of(day(10, false, true), day(11, true, true), day(12, false, true)))).isZero();
        // Only the last three days count: an older day of leftovers does not.
        assertThat(Appetite.change(List.of(day(9, true, false), day(10, false, true), day(11, false, true), day(12, false, true))))
                .isEqualTo(1);
    }
}
