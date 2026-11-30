package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.acceptance.TaskPhase.Facts;
import com.smartcattle.core_service.domain.operations.acceptance.TaskPhase.Late;
import com.smartcattle.core_service.domain.operations.acceptance.TaskPhase.Phase;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;

/** One phase and one lateness a task (spec 2026-11-29-trang-thai-viec-design, mục 3), every row of the tables. */
class TaskPhaseTest {
    static final LocalDateTime START = LocalDateTime.of(2026, 11, 29, 16, 0), DUE = START.plusMinutes(30);

    static Facts planned() {
        return new Facts("PLANNED", "OPEN", false, START, DUE, null, null, false, false);
    }

    @Test
    void workNotStartedIsUpcomingBeforeItsTimeAndDueFromIt() {
        var before = TaskPhase.of(planned(), START.minusMinutes(5));
        assertThat(before.phase()).isEqualTo(Phase.UPCOMING);
        assertThat(before.lateness().kind()).isEqualTo(Late.NONE);
        var at = TaskPhase.of(planned(), START.plusMinutes(12));
        assertThat(at.phase()).isEqualTo(Phase.DUE);
        // Past its start, not yet past its end: it began late, nobody is charged.
        assertThat(at.lateness().kind()).isEqualTo(Late.START_LATE);
        assertThat(at.lateness().minutes()).isEqualTo(12);
    }

    @Test
    void openWorkPastItsEndIsOverdueBeforeTheScanChargesIt() {
        var r = TaskPhase.of(planned(), DUE.plusMinutes(45));
        assertThat(r.phase()).isEqualTo(Phase.DUE);
        assertThat(r.lateness().kind()).isEqualTo(Late.OVERDUE);
        assertThat(r.lateness().minutes()).isEqualTo(45);
        assertThat(r.lateness().charged()).isFalse();
    }

    @Test
    void startedWorkIsInProgressAndItsLateStartIsRemembered() {
        var f = new Facts("IN_PROGRESS", "OPEN", false, START, DUE, START.plusMinutes(20), null, false, false);
        var r = TaskPhase.of(f, START.plusMinutes(25));
        assertThat(r.phase()).isEqualTo(Phase.IN_PROGRESS);
        assertThat(r.lateness().kind()).isEqualTo(Late.START_LATE);
        assertThat(r.lateness().minutes()).isEqualTo(20);
        var onTime = new Facts("IN_PROGRESS", "OPEN", false, START, DUE, START.minusMinutes(5), null, false, false);
        assertThat(TaskPhase.of(onTime, START.plusMinutes(10)).lateness().kind()).isEqualTo(Late.NONE);
    }

    @Test
    void reviewStatesAndBlockedWorkComeBeforeTheTaskStatus() {
        var submitted = new Facts("IN_PROGRESS", "SUBMITTED", false, START, DUE, START, START.plusMinutes(25), false, false);
        assertThat(TaskPhase.of(submitted, DUE.plusHours(2)).phase()).isEqualTo(Phase.SUBMITTED);
        // Handed in on time: no lateness however long the owner takes.
        assertThat(TaskPhase.of(submitted, DUE.plusHours(2)).lateness().kind()).isEqualTo(Late.NONE);
        var returned = new Facts("IN_PROGRESS", "RETURNED", false, START, DUE, START, null, false, false);
        assertThat(TaskPhase.of(returned, START.plusMinutes(10)).phase()).isEqualTo(Phase.RETURNED);
        var blocked = new Facts("IN_PROGRESS", "OPEN", true, START, DUE, START, null, false, false);
        assertThat(TaskPhase.of(blocked, START.plusMinutes(10)).phase()).isEqualTo(Phase.BLOCKED);
        var blockedPlanned = new Facts("PLANNED", "OPEN", true, START, DUE, null, null, false, false);
        assertThat(TaskPhase.of(blockedPlanned, START.minusMinutes(10)).phase()).isEqualTo(Phase.BLOCKED);
    }

    @Test
    void finishedWorkIsLateOnlyWhenChargedAndAnExcuseIsShown() {
        var done = new Facts("COMPLETED", "ACCEPTED", false, START, DUE, START, DUE.plusMinutes(40), true, false);
        var r = TaskPhase.of(done, DUE.plusHours(3));
        assertThat(r.phase()).isEqualTo(Phase.DONE);
        assertThat(r.lateness().kind()).isEqualTo(Late.OVERDUE);
        assertThat(r.lateness().minutes()).isEqualTo(40);
        assertThat(r.lateness().charged()).isTrue();
        var excused = new Facts("COMPLETED", "ACCEPTED", false, START, DUE, START, DUE.plusMinutes(40), true, true);
        assertThat(TaskPhase.of(excused, DUE.plusHours(3)).lateness().excused()).isTrue();
        var onTime = new Facts("COMPLETED", "ACCEPTED", false, START, DUE, START, DUE.minusMinutes(1), false, false);
        assertThat(TaskPhase.of(onTime, DUE.plusHours(3)).lateness().kind()).isEqualTo(Late.NONE);
    }

    @Test
    void cancelledWorkIsNeverLateAndWorkWithoutTimesHasNoLateness() {
        var cancelled = new Facts("CANCELLED", "OPEN", false, START, DUE, null, null, false, false);
        var r = TaskPhase.of(cancelled, DUE.plusHours(5));
        assertThat(r.phase()).isEqualTo(Phase.CANCELLED);
        assertThat(r.lateness().kind()).isEqualTo(Late.NONE);
        var untimed = new Facts("PLANNED", null, false, null, null, null, null, false, false);
        assertThat(TaskPhase.of(untimed, DUE).phase()).isEqualTo(Phase.UPCOMING);
        assertThat(TaskPhase.of(untimed, DUE).lateness().kind()).isEqualTo(Late.NONE);
    }
}
