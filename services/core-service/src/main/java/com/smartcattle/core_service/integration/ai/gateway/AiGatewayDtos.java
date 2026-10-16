package com.smartcattle.core_service.integration.ai.gateway;

import java.time.Duration;
import java.util.List;
import java.util.Objects;

public final class AiGatewayDtos {
    private AiGatewayDtos() { }
    public enum Provider { OPENAI, ANTHROPIC, GEMINI, DEEPSEEK }
    public enum Capability { INTENT, ACTION_DRAFT, ADVICE }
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
    }
}
