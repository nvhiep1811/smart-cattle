package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Metadata only. All unknown usage/cost remains explicit; amounts are reported-token estimates, not invoices. */
@Slf4j
public final class AiGatewayTelemetry implements AiAttemptObserver {
    private static final Set<String> OUTCOMES = Stream.concat(Stream.of("SUCCESS"), Arrays.stream(FailureKind.values()).map(Enum::name))
            .collect(Collectors.toUnmodifiableSet());
    private static final Set<ErrorCode> TERMINAL_CODES = Set.of(
            ErrorCode.SERVICE_UNAVAILABLE, ErrorCode.AI_PROVIDER_RATE_LIMITED,
            ErrorCode.AI_PROVIDER_CIRCUIT_OPEN, ErrorCode.INVALID_INPUT);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private final MeterRegistry registry;
    private final AiPriceCatalogProperties pricing;
    private final Clock clock;

    public AiGatewayTelemetry(MeterRegistry registry, AiPriceCatalogProperties pricing, Clock clock) {
        this.registry = registry; this.pricing = pricing; this.clock = clock;
    }

    @Override public void record(Capability capability, Route route, long elapsedNanos, String outcome, GenerationOutput output) {
        recordTags(routeTags(capability, route), route, elapsedNanos, outcome, output);
    }
    @Override public void record(CredentialSource source, Capability capability, Route route, long elapsedNanos, String outcome, GenerationOutput output) {
        recordTags(routeTags(capability, route).and("credential_source", source.name()), route, elapsedNanos, outcome, output);
    }
    private void recordTags(Tags routeTags, Route route, long elapsedNanos, String outcome, GenerationOutput output) {
        Tags tags = routeTags.and("outcome", outcome != null && OUTCOMES.contains(outcome) ? outcome : "INTERNAL");
        registry.counter("smartcattle.ai.provider.attempts", tags).increment();
        String ref = MDC.get("agentRef");
        if (ref != null) log.info("Agent ref={} provider={} outcome={} elapsedMs={}", ref, route.provider(),
                outcome != null && OUTCOMES.contains(outcome) ? outcome : "INTERNAL",
                TimeUnit.NANOSECONDS.toMillis(elapsedNanos));
        Timer.builder("smartcattle.ai.provider.latency").tags(tags).publishPercentileHistogram()
                .minimumExpectedValue(Duration.ofMillis(1)).maximumExpectedValue(Duration.ofSeconds(60))
                .serviceLevelObjectives(Duration.ofMillis(1), Duration.ofMillis(10), Duration.ofMillis(50),
                        Duration.ofMillis(100), Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(5),
                        Duration.ofSeconds(10), Duration.ofSeconds(30), Duration.ofSeconds(60))
                .register(registry).record(Math.max(0, elapsedNanos), TimeUnit.NANOSECONDS);
        Integer input = output == null ? null : output.promptTokens();
        Integer completion = output == null ? null : output.completionTokens();
        usage(tags, "input", input);
        usage(tags, "output", completion);
        if (!known(input) || !known(completion)) {
            cost(tags, "UNKNOWN", "USAGE_UNKNOWN", "UNKNOWN"); return;
        }
        var price = pricing.prices().stream().filter(entry -> entry.provider() == route.provider() && entry.model().equals(route.model())).findFirst();
        if (price.isEmpty()) { cost(tags, "UNKNOWN", "PRICE_UNAVAILABLE", "UNKNOWN"); return; }
        var reviewed = price.get();
        if (!reviewed.currentAt(clock.instant())) { cost(tags, "UNKNOWN", "PRICE_NOT_CURRENT", reviewed.revision()); return; }
        BigDecimal amount = reviewed.inputUsdPerMillion().multiply(BigDecimal.valueOf(input))
                .add(reviewed.outputUsdPerMillion().multiply(BigDecimal.valueOf(completion))).divide(MILLION);
        cost(tags, "KNOWN", "REPORTED_TOKENS", reviewed.revision());
        registry.counter("smartcattle.ai.provider.cost.usd", tags.and("price_revision", reviewed.revision())).increment(amount.doubleValue());
    }

    private void usage(Tags tags, String direction, Integer tokens) {
        registry.counter("smartcattle.ai.provider.usage", tags.and("direction", direction, "status", known(tokens) ? "KNOWN" : "UNKNOWN")).increment();
        if (known(tokens)) registry.counter("smartcattle.ai.provider.tokens." + direction, tags).increment(tokens);
    }
    private static boolean known(Integer tokens) { return tokens != null && tokens >= 0; }
    private void cost(Tags tags, String status, String reason, String revision) {
        registry.counter("smartcattle.ai.provider.cost.estimates", tags.and("status", status, "reason", reason, "price_revision", revision)).increment();
    }
    private static Tags routeTags(Capability capability, Route route) {
        return Tags.of("provider", route.provider().name(), "model", route.model(), "capability", capability.name());
    }
    @Override public void dispatched(Capability capability, Route route) {
        registry.counter("smartcattle.ai.provider.invocations", routeTags(capability, route)).increment();
    }
    @Override public void fallback(Capability capability, Route route) {
        registry.counter("smartcattle.ai.provider.fallbacks", routeTags(capability, route)).increment();
    }
    @Override public void dispatched(CredentialSource source, Capability capability, Route route) {
        registry.counter("smartcattle.ai.provider.invocations", routeTags(capability, route).and("credential_source", source.name())).increment();
    }
    @Override public void fallback(CredentialSource source, Capability capability, Route route) {
        registry.counter("smartcattle.ai.provider.fallbacks", routeTags(capability, route).and("credential_source", source.name())).increment();
    }
    @Override public void circuit(Capability capability, Route route, IntSupplier state) {
        Gauge.builder("smartcattle.ai.provider.circuit.state", state, IntSupplier::getAsInt)
                .tags(routeTags(capability, route)).strongReference(true).register(registry);
    }
    @Override public void terminalFailure(Capability capability, ErrorCode code, AiFailureEvidence evidence) {
        ErrorCode safeCode = code != null && TERMINAL_CODES.contains(code) ? code : ErrorCode.SERVICE_UNAVAILABLE;
        AiFailureEvidence safeEvidence = evidence != null ? evidence : AiFailureEvidence.UNKNOWN;
        registry.counter("smartcattle.ai.provider.terminal.failures",
                Tags.of("capability", capability.name(), "error_code", safeCode.name(), "evidence", safeEvidence.name()))
                .increment();
    }
    @Override public void terminalFailure(CredentialSource source, Capability capability, ErrorCode code, AiFailureEvidence evidence) {
        ErrorCode safeCode = code != null && TERMINAL_CODES.contains(code) ? code : ErrorCode.SERVICE_UNAVAILABLE;
        AiFailureEvidence safeEvidence = evidence != null ? evidence : AiFailureEvidence.UNKNOWN;
        registry.counter("smartcattle.ai.provider.terminal.failures",
                Tags.of("capability", capability.name(), "error_code", safeCode.name(),
                        "evidence", safeEvidence.name(), "credential_source", source.name()))
                .increment();
    }
}
