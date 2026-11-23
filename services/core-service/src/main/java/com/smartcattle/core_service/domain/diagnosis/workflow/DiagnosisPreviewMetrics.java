package com.smartcattle.core_service.domain.diagnosis.workflow;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.EnumMap;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Fixed-cardinality timings only; no caller data, identifiers or exception messages. */
@Component
@RequiredArgsConstructor
@Slf4j
final class DiagnosisPreviewMetrics {
    static final String NAME = "smartcattle.diagnosis.preview.stage.duration";
    enum Stage { ADMISSION, DISPATCH, AI, DB_INSERT, R2_PUT, DB_FINALIZE, REPLAY, TOTAL }
    enum Path { UNCLASSIFIED, FRESH, REPLAY }

    private final MeterRegistry registry;

    Timing start() { return new Timing(); }

    final class Timing implements AutoCloseable {
        private final long started = System.nanoTime();
        private final EnumMap<Stage, Double> milliseconds = new EnumMap<>(Stage.class);
        private Path path = Path.UNCLASSIFIED;
        private String outcome = "error";
        private boolean closed;

        void path(Path value) { path = value; }

        <T> T measure(Stage stage, Supplier<T> operation) {
            long begin = System.nanoTime();
            String result = "error";
            try {
                T value = operation.get();
                result = "success";
                return value;
            } finally {
                record(stage, result, System.nanoTime() - begin);
            }
        }

        void run(Stage stage, Runnable operation) {
            measure(stage, () -> { operation.run(); return null; });
        }

        <T> T success(T value) { outcome = "success"; return value; }

        private void record(Stage stage, String result, long nanos) {
            long elapsed = Math.max(0, nanos);
            milliseconds.put(stage, Math.round(elapsed / 1_000.0) / 1_000.0);
            try {
                registry.timer(NAME, "stage", stage.name().toLowerCase(Locale.ROOT),
                        "outcome", result, "path", path.name().toLowerCase(Locale.ROOT))
                    .record(elapsed, TimeUnit.NANOSECONDS);
            } catch (RuntimeException unavailable) {
                // Observability must never replace an exception, retry a PUT or undo a completed preview.
            }
        }

        @Override public void close() {
            if (closed) return;
            closed = true;
            record(Stage.TOTAL, outcome, System.nanoTime() - started);
            try {
                log.info("Diagnosis preview timing path={} outcome={} stage_ms={}", path, outcome, milliseconds);
            } catch (RuntimeException unavailable) {
                // Logging failure is also non-authoritative and must not change the operation.
            }
        }
    }
}
