package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class AiGatewayDtos {
    private AiGatewayDtos() { }
    public enum Provider { OPENAI, ANTHROPIC, GEMINI, DEEPSEEK }
    public enum Capability { INTENT, ACTION_DRAFT, ADVICE }
    public enum CredentialSource { PLATFORM, FARM }
    public record CredentialRef(CredentialSource source, UUID farmId, Provider provider, UUID credentialId, long revision) {
        public CredentialRef {
            Objects.requireNonNull(source); Objects.requireNonNull(provider);
            if (source == CredentialSource.FARM && (farmId == null || credentialId == null || revision < 1)
                    || source == CredentialSource.PLATFORM && (credentialId != null || revision != 0)) throw new IllegalArgumentException("Invalid credential reference");
        }
        @Override public String toString() { return "CredentialRef[source=" + source + ", redacted]"; }
    }
    public enum FailureKind {
        RATE_LIMIT, SERVER, TIMEOUT, NETWORK, BUSY, CIRCUIT, STRUCTURED_OUTPUT,
        AUTHENTICATION, CONFIGURATION, INVALID_INPUT, INTERNAL;
        public boolean allowsFallback() {
            return switch (this) {
                case RATE_LIMIT, SERVER, TIMEOUT, NETWORK, BUSY, CIRCUIT, STRUCTURED_OUTPUT -> true;
                default -> false;
            };
        }
    }
    public record Route(Provider provider, String model, Duration timeout, int maxConcurrentCalls) {
        public Route {
            Objects.requireNonNull(provider);
            Objects.requireNonNull(timeout);
            if (model == null || !model.matches("[A-Za-z0-9._:/-]{1,128}")
                    || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(30)) > 0
                    || maxConcurrentCalls < 1 || maxConcurrentCalls > 16) {
                throw new IllegalArgumentException("Invalid AI route configuration");
            }
        }
    }
    public record FunctionDeclaration(String name, String description, String inputSchema) { }
    public record FunctionDraft(String name, String arguments) {
        @Override public String toString() { return "FunctionDraft[redacted]"; }
    }
    public record GenerationRequest(Capability capability, String system, String user,
                                    String outputSchema, List<FunctionDeclaration> functions) {
        public GenerationRequest { functions = functions == null ? List.of() : List.copyOf(functions); }
        @Override public String toString() { return "GenerationRequest[capability=" + capability + ", redacted]"; }
    }
    public record GenerationOutput(String text, List<FunctionDraft> functions,
                                   Integer promptTokens, Integer completionTokens) {
        public GenerationOutput { functions = functions == null ? List.of() : List.copyOf(functions); }
        @Override public String toString() { return "GenerationOutput[redacted]"; }
    }
    @FunctionalInterface public interface ProviderCall {
        GenerationOutput call(Route route, GenerationRequest request);
        default PreparedCall prepare(AiInvocationContext context, AiRoutePlan.Attempt attempt, GenerationRequest request) {
            if (context != null) context.requireLegacyAllowed();
            return new PreparedCall() { @Override public GenerationOutput call() { return ProviderCall.this.call(attempt.route(), request); } };
        }
    }
    public interface PreparedCall extends AutoCloseable {
        GenerationOutput call();
        default GenerationOutput callBefore(long deadlineNanos) {
            if (System.nanoTime() >= deadlineNanos || Thread.currentThread().isInterrupted())
                throw new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.NO_DISPATCH);
            return call();
        }
        default void outcome(RuntimeException failure) { }
        @Override default void close() { }
    }
}
