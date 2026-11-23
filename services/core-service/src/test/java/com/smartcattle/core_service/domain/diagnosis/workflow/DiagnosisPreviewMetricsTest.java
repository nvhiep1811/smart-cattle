package com.smartcattle.core_service.domain.diagnosis.workflow;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class DiagnosisPreviewMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    @AfterEach void closeRegistry() { registry.close(); }

    @Test void errorsKeepTheirIdentityAndNeverLogTheirMessage(CapturedOutput output) {
        var metrics = new DiagnosisPreviewMetrics(registry);
        var original = new IllegalStateException("PRIVATE_FIXTURE_PROVIDER_FAILURE");
        assertThatThrownBy(() -> {
            try (var timing = metrics.start()) {
                timing.path(DiagnosisPreviewMetrics.Path.FRESH);
                timing.measure(DiagnosisPreviewMetrics.Stage.R2_PUT, () -> { throw original; });
            }
        }).isSameAs(original);
        assertThat(registry.get(DiagnosisPreviewMetrics.NAME)
            .tags("stage", "r2_put", "outcome", "error", "path", "fresh").timer().count()).isEqualTo(1);
        assertThat(registry.get(DiagnosisPreviewMetrics.NAME)
            .tags("stage", "total", "outcome", "error", "path", "fresh").timer().count()).isEqualTo(1);
        assertThat(output.getAll()).contains("Diagnosis preview timing", "R2_PUT=")
            .doesNotContain("PRIVATE_FIXTURE_PROVIDER_FAILURE");
    }

    @Test void brokenMetricsCannotChangeAnOperationResultOrException() {
        MeterRegistry registry = mock(MeterRegistry.class);
        when(registry.timer(anyString(), any(String[].class))).thenThrow(new IllegalStateException("registry down"));
        var metrics = new DiagnosisPreviewMetrics(registry);
        var calls = new AtomicInteger();
        try (var timing = metrics.start()) {
            timing.path(DiagnosisPreviewMetrics.Path.FRESH);
            assertThat(timing.success(timing.measure(DiagnosisPreviewMetrics.Stage.DB_FINALIZE,
                () -> { calls.incrementAndGet(); return "committed"; })))
                .isEqualTo("committed");
        }
        assertThat(calls).hasValue(1);
        var original = new IllegalArgumentException("original");
        assertThatThrownBy(() -> {
            try (var timing = metrics.start()) {
                timing.measure(DiagnosisPreviewMetrics.Stage.AI, () -> { throw original; });
            }
        }).isSameAs(original);
    }

    @Test void totalIsRecordedOnceAndTagsOnlyHaveFixedOperationalDimensions() {
        var timing = new DiagnosisPreviewMetrics(registry).start();
        timing.path(DiagnosisPreviewMetrics.Path.REPLAY);
        assertThat(timing.success(timing.measure(DiagnosisPreviewMetrics.Stage.REPLAY, () -> "stored"))).isEqualTo("stored");
        timing.close(); timing.close();
        assertThat(registry.get(DiagnosisPreviewMetrics.NAME)
            .tags("stage", "total", "outcome", "success", "path", "replay").timer().count()).isEqualTo(1);
        assertThat(registry.getMeters()).allSatisfy(meter ->
            assertThat(meter.getId().getTags()).extracting(Tag::getKey)
                .containsExactlyInAnyOrder("stage", "outcome", "path"));
    }
}
