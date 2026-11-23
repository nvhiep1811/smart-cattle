package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import java.util.function.IntSupplier;

/** Deliberately excludes identity, input/output and credentials; not business quota metering. */
@FunctionalInterface
public interface AiAttemptObserver {
    void record(Capability capability, Route route, long elapsedNanos, String outcome, GenerationOutput output);
    default void dispatched(Capability capability, Route route) { }
    default void fallback(Capability capability, Route route) { }
    default void circuit(Capability capability, Route route, IntSupplier state) { }
    default void terminalFailure(Capability capability, ErrorCode code, AiFailureEvidence evidence) { }
    default void record(CredentialSource source, Capability capability, Route route, long elapsed, String outcome, GenerationOutput output) { record(capability, route, elapsed, outcome, output); }
    default void dispatched(CredentialSource source, Capability capability, Route route) { dispatched(capability, route); }
    default void fallback(CredentialSource source, Capability capability, Route route) { fallback(capability, route); }
    default void terminalFailure(CredentialSource source, Capability capability, ErrorCode code, AiFailureEvidence evidence) { terminalFailure(capability, code, evidence); }
    static AiAttemptObserver noop() { return (capability, route, elapsed, outcome, output) -> { }; }
}
