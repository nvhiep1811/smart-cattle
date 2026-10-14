package com.smartcattle.core_service.integration.ai.gateway;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import java.util.function.IntSupplier;

/** Deliberately excludes identity, input/output and credentials; not business quota metering. */
@FunctionalInterface
public interface AiAttemptObserver {
    void record(Capability capability, Route route, long elapsedNanos, String outcome, GenerationOutput output);
    default void dispatched(Capability capability, Route route) { }
    default void fallback(Capability capability, Route route) { }
    default void circuit(Capability capability, Route route, IntSupplier state) { }
    static AiAttemptObserver noop() { return (capability, route, elapsed, outcome, output) -> { }; }
}
