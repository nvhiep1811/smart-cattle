package com.smartcattle.core_service.integration.ai;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;

/** Fresh dispatch metrics only: never includes user, farm, object or provider text. */
public final class VisionScopeMetrics {
    private static final Set<String> DECISIONS = Set.of("ACCEPTED", "NOT_CHECKED", "IMAGE_OUT_OF_SCOPE",
        "IMAGE_SCOPE_UNCERTAIN", "INVALID_INPUT", "UNKNOWN");
    private final MeterRegistry registry;

    public VisionScopeMetrics(MeterRegistry registry) { this.registry = Objects.requireNonNull(registry); }

    public void record(String decision, boolean requireGate, Duration elapsed) {
        if (!DECISIONS.contains(decision) || elapsed == null || elapsed.isNegative()) {
            throw new IllegalArgumentException("Invalid scope metric");
        }
        String mode = requireGate ? "required" : "optional";
        registry.counter("smartcattle.vision.scope.requests", "decision", decision, "require_mode", mode).increment();
        registry.timer("smartcattle.vision.scope.duration", "decision", decision, "require_mode", mode).record(elapsed);
    }
}
