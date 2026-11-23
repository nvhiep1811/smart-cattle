package com.smartcattle.core_service.domain.operations.careplan;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.TaskKind;
import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A stretch of a lot's plan changed: the rest of an edited row keeps its days and step, and nothing else moves. */
class PlanEditsTest {
    static Task feed(int from, int to, int bags) {
        return new Task(TaskKind.FEED, "Cho ăn", LocalTime.of(6, 0), 30, from, to, BigDecimal.valueOf(bags), "bao/con", "feed",
                null, null, null, null, null);
    }

    static Task bath(int from, int to) {
        return new Task(TaskKind.CARE, "Tắm bò", LocalTime.of(9, 0), 30, from, to, null, null, "bath", null, null, null, null, 7);
    }

    static String span(Task t) {
        return t.title() + " " + t.fromDay() + "-" + t.toDay() + (t.quantity() == null ? "" : " x" + t.quantity());
    }

    @Test
    void aStretchInTheMiddleSplitsTheRowInThree() {
        var rows = PlanEdits.edit(List.of(feed(1, 40, 1)), "06:00|Cho ăn", 10, 20, feed(1, 1, 2));
        assertThat(rows.stream().map(PlanEditsTest::span)).containsExactly("Cho ăn 1-9 x1", "Cho ăn 10-20 x2", "Cho ăn 21-40 x1");
    }

    @Test
    void takingDaysOutOfAStepKeepsTheRestOnItsStep() {
        // Tắm on 2, 9, 16, 23, 30, 37; days 10–20 taken out leaves 2, 9 and 23, 30, 37.
        var rows = PlanEdits.edit(List.of(bath(2, 37)), "09:00|Tắm bò", 10, 20, null);
        assertThat(rows.stream().map(PlanEditsTest::span)).containsExactly("Tắm bò 2-9", "Tắm bò 23-37");
        assertThat(rows.get(1).every()).isEqualTo(7);
    }

    @Test
    void aNewRowIsAddedAndOtherRowsStayAsTheyAre() {
        var noon = new Task(TaskKind.FEED, "Cho ăn trưa", LocalTime.of(11, 0), 30, 1, 1, BigDecimal.ONE, "bao/con", "feed",
                null, null, null, null, null);
        var rows = PlanEdits.edit(List.of(feed(1, 40, 1), bath(2, 37)), null, 12, 14, noon);
        assertThat(rows.stream().map(PlanEditsTest::span)).containsExactly("Cho ăn 1-40 x1", "Tắm bò 2-37", "Cho ăn trưa 12-14 x1");
    }

    @Test
    void rowsSharingASlotMayNotFallOnTheSameDay() {
        assertThat(PlanEdits.clash(List.of(feed(1, 9, 1), feed(10, 40, 2)))).isFalse();
        assertThat(PlanEdits.clash(List.of(feed(1, 10, 1), feed(10, 40, 2)))).isTrue();
        // Same slot, steps that never meet.
        assertThat(PlanEdits.clash(List.of(bath(2, 37), bath(3, 38)))).isFalse();
    }
}
