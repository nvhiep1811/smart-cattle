package com.smartcattle.core_service.domain.operations.acceptance;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A plan task's type read from its title when it names none. */
class TaskTaxonomyTest {
    @Test
    void videoIsNotAskedForYet() {
        // Listed (labels, icons) but not open: no task, method or plan may ask for a video.
        assertThat(TaskTaxonomy.KINDS).contains("vid");
        assertThat(TaskTaxonomy.asked("vid")).isFalse();
        assertThat(TaskTaxonomy.asked("cam")).isTrue();
        assertThat(TaskTaxonomy.asked("trough")).isTrue();
        assertThat(TaskTaxonomy.asked("xyz")).isFalse();
    }

    @Test
    void aVaccinationAsksForAPhotoNeverAVideo() {
        // The app takes photos only: a vaccination is shown by its tags, the drug's batch number and a photo.
        var vacc = TaskTaxonomy.type("vacc").orElseThrow();
        assertThat(vacc.evidence()).extracting(TaskTaxonomy.Evidence::kind).containsExactly("tag", "doc", "cam");
        assertThat(TaskTaxonomy.CATALOG.types().stream().flatMap(t -> t.evidence().stream()))
                .noneMatch(e -> e.kind().equals("vid"));
        assertThat(TaskTaxonomy.catalog("en").types().stream().filter(t -> t.key().equals("vacc")).findFirst().orElseThrow()
                .evidence()).extracting(TaskTaxonomy.Evidence::label).containsExactly("Ear tag", "Drug batch no.", "Vaccination photo");
    }

    @Test
    void bathingAndHoofTrimmingAreTheirOwnWork() {
        assertThat(TaskTaxonomy.ofPlanTask("CARE", "Tắm bò", null)).isEqualTo("bath");
        assertThat(TaskTaxonomy.ofPlanTask("CARE", "Chải lông", null)).isEqualTo("bath");
        assertThat(TaskTaxonomy.ofPlanTask("CARE", "Cắt móng", null)).isEqualTo("hoof");
        // A care task naming nothing known is other work, not a guess at the cows.
        assertThat(TaskTaxonomy.ofPlanTask("CARE", "Việc lặt vặt", null)).isEqualTo("other");
    }
}
