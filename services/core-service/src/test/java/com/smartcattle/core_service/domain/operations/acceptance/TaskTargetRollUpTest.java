package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Target;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A task done one value per cow (a case's treatment dose): what it hands in is the cows' values and their ear tags. */
class TaskTargetRollUpTest {
    static final List<Evidence> DOSE = List.of(new Evidence("tag", "Thẻ tai", false),
            new Evidence("num", "Liều đã tiêm (ml)", false), new Evidence("cam", "Ảnh nhãn lọ thuốc", true));

    static Spec spec(List<Submitted> submitted) {
        return new Spec(UUID.randomUUID(), "treat", "verify", DOSE, submitted, null, null, 0, 2, null, null, null, null,
                List.of(), null);
    }

    static Target cow(String code, int position, List<Submitted> results, String skipped) {
        return new Target(UUID.randomUUID(), code, position, results, skipped, LocalDateTime.of(2026, 12, 9, 15, 20),
                null, null, null, null, false, null, null, null);
    }

    @Test
    void theEarTagsAreTheCowsGivenTheirDoseNotTheOnesSkipped() {
        var list = List.of(cow("SC-27025", 0, List.of(new Submitted(1, 30)), null),
                cow("SC-27026", 1, List.of(), "NOT_FOUND"));
        var rolled = TaskTargetService.rollUp(spec(List.of()), list);
        assertThat(rolled).containsExactly(new Submitted(0, List.of("SC-27025")), new Submitted(1, List.of(30)));
        assertThat(TaskReviewService.missing(spec(rolled))).isZero();
    }

    @Test
    void earTagsTheWorkerTypedThemselvesAreKept() {
        var typed = new Submitted(0, List.of("SC-27025"));
        var list = List.of(cow("SC-27025", 0, List.of(new Submitted(1, 30)), null),
                cow("SC-27026", 1, List.of(new Submitted(1, 28)), null));
        assertThat(TaskTargetService.rollUp(spec(List.of(typed)), list))
                .containsExactly(typed, new Submitted(1, List.of(30, 28)));
    }
}
