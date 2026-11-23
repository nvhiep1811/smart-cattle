package com.smartcattle.core_service.domain.operations.careplan;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TaskKind;
import java.time.LocalTime;
import org.junit.jupiter.api.Test;

/** A plan task every few days: the days it falls on, how often within a stretch, and where it ends. */
class CarePlanTaskTest {
    static Task every(int days, int from, int to) {
        return new Task(TaskKind.CARE, "Tắm bò", LocalTime.of(8, 0), 30, from, to, null, null, null, null, null, null, null, days);
    }

    @Test
    void itFallsOnlyOnItsStepFromTheFirstDay() {
        Task bath = every(7, 2, 37);
        assertThat(bath.on(2)).isTrue();
        assertThat(bath.on(9)).isTrue();
        assertThat(bath.on(10)).isFalse();
        assertThat(bath.on(44)).isFalse();
    }

    @Test
    void itCountsItsTimesWithinAStretch() {
        Task bath = every(7, 2, 37);
        assertThat(bath.timesWithin(1, 40)).isEqualTo(6);
        // From day 10 on: 16, 23, 30, 37.
        assertThat(bath.timesWithin(10, 40)).isEqualTo(4);
        assertThat(bath.timesWithin(38, 40)).isZero();
        assertThat(every(1, 1, 40).timesWithin(15, 40)).isEqualTo(26);
    }

    @Test
    void itEndsOnItsLastTimeNoLaterThanTheDayGiven() {
        assertThat(every(7, 2, 40).until(40).toDay()).isEqualTo(37);
        assertThat(every(7, 2, 40).until(26).toDay()).isEqualTo(23);
        assertThat(every(1, 1, 40).until(30).toDay()).isEqualTo(30);
        // A task without a step runs every day.
        assertThat(new Task(TaskKind.CARE, "Dọn", LocalTime.NOON, 30, 1, 40, null, null).every()).isEqualTo(1);
    }
}
