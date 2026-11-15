package com.smartcattle.core_service.integration.ai.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.test.context.TestConfiguration;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntSupplier;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiGatewayObservationTest {
    @Test void contextualMetricsHaveOnlyClosedCredentialSourceAndKeepUnknownUsage() {
        var registry = new SimpleMeterRegistry();
        try {
            var observer = observer(registry);
            observer.record(CredentialSource.FARM, Capability.INTENT, route, 10, "SUCCESS", null);
            observer.dispatched(CredentialSource.FARM, Capability.INTENT, route);
            observer.fallback(CredentialSource.PLATFORM, Capability.INTENT, route);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("credential_source", "FARM", "direction", "input", "status", "UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.invocations").tag("credential_source", "FARM").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.fallbacks").tag("credential_source", "PLATFORM").counter().count()).isEqualTo(1);
            assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags()).allSatisfy(tag ->
                    assertThat(tag.getKey()).isNotIn("farm_id", "user_id", "credential_id", "key", "prompt")));
            assertThat(registry.find("smartcattle.ai.provider.tokens.input").counter()).isNull();
        } finally { registry.close(); }
    }
    private static final Instant NOW = Instant.parse("2026-10-14T00:00:00Z");
    private final Route route = new Route(Provider.OPENAI, "fixture-model", Duration.ofSeconds(1), 1);

    private AiAttemptObserver observer(MeterRegistry registry) {
        return new AiGatewayConfiguration().aiAttemptObserver(registry, new AiPriceCatalogProperties(List.of()));
    }

    @Test void missingUsageIsExplicitlyUnknownRatherThanZeroCost() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.INTENT, route, 10, "SUCCESS", null);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("direction", "input", "status", "UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("direction", "output", "status", "UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.cost.estimates").tags("status", "UNKNOWN", "reason", "USAGE_UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.find("smartcattle.ai.provider.cost.usd").counter()).isNull();
            assertThat(registry.find("smartcattle.ai.provider.tokens.input").counter()).isNull();
        } finally { registry.close(); }
    }

    @Test void partialUsageKeepsKnownTokensAndUnknownCost() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.ADVICE, route, 10, "SUCCESS", new GenerationOutput("private text", List.of(), 12, null));
            assertThat(registry.get("smartcattle.ai.provider.tokens.input").counter().count()).isEqualTo(12);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("direction", "input", "status", "KNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("direction", "output", "status", "UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.cost.estimates").tag("status", "UNKNOWN").counter().count()).isEqualTo(1);
        } finally { registry.close(); }
    }

    @Test void knownUsageWithoutReviewedPriceStillHasUnknownCost() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.INTENT, route, 10, "SUCCESS", new GenerationOutput("private text", List.of(), 12, 34));
            assertThat(registry.get("smartcattle.ai.provider.cost.estimates").tags("status", "UNKNOWN", "reason", "PRICE_UNAVAILABLE").counter().count()).isEqualTo(1);
            assertThat(registry.find("smartcattle.ai.provider.cost.usd").counter()).isNull();
        } finally { registry.close(); }
    }

    @Test void latencyHasHistogramAndLabelsNeverIncludeOutputOrIdentity() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.INTENT, route, Duration.ofMillis(12).toNanos(), "SUCCESS", new GenerationOutput("private user text", List.of(), null, null));
            var timer = registry.get("smartcattle.ai.provider.latency").timer();
            assertThat(timer.takeSnapshot().histogramCounts()).isNotEmpty();
            assertThat(registry.getMeters()).allSatisfy(meter -> {
                assertThat(meter.getId().getTags()).allSatisfy(tag -> {
                    assertThat(tag.getKey()).isNotIn("user", "farm", "client", "prompt", "response", "input");
                    assertThat(tag.getValue()).doesNotContain("private user text");
                });
            });
        } finally { registry.close(); }
    }

    @Test void arbitraryOutcomeCannotCreateUnboundedMetricLabel() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.INTENT, route, 10, "user-secret@example.test", null);
            assertThat(registry.get("smartcattle.ai.provider.attempts").tag("outcome", "INTERNAL").counter().count()).isEqualTo(1);
            assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags()).noneSatisfy(tag ->
                    assertThat(tag.getValue()).isEqualTo("user-secret@example.test")));
        } finally { registry.close(); }
    }

    private AiPriceCatalogProperties.Price price(String model, Instant until, BigDecimal input, BigDecimal output) {
        return new AiPriceCatalogProperties.Price(Provider.OPENAI, model, "fixture-price-r1",
                URI.create("https://pricing.example.test/reviewed"), NOW.minusSeconds(60), NOW.minusSeconds(60), until, input, output);
    }

    @Test void estimateUsesExactReportedTokensAndReviewedRevision() {
        var registry = new SimpleMeterRegistry();
        try {
            var prices = new AiPriceCatalogProperties(List.of(price("fixture-model", NOW.plusSeconds(60), new BigDecimal("2"), new BigDecimal("4"))));
            var observer = new AiGatewayTelemetry(registry, prices, Clock.fixed(NOW, ZoneOffset.UTC));
            observer.record(Capability.INTENT, route, 10, "SUCCESS", new GenerationOutput("private", List.of(), 1000, 500));
            assertThat(registry.get("smartcattle.ai.provider.cost.usd").tag("price_revision", "fixture-price-r1").counter().count()).isEqualTo(0.004);
            assertThat(registry.get("smartcattle.ai.provider.cost.estimates").tags("status", "KNOWN", "reason", "REPORTED_TOKENS").counter().count()).isEqualTo(1);
        } finally { registry.close(); }
    }

    @Test void expiredOrDifferentModelPriceCannotInventCost() {
        for (var price : List.of(price("fixture-model", NOW, BigDecimal.ONE, BigDecimal.ONE),
                price("another-model", NOW.plusSeconds(60), BigDecimal.ONE, BigDecimal.ONE))) {
            var registry = new SimpleMeterRegistry();
            try {
                var observer = new AiGatewayTelemetry(registry, new AiPriceCatalogProperties(List.of(price)), Clock.fixed(NOW, ZoneOffset.UTC));
                observer.record(Capability.INTENT, route, 10, "SUCCESS", new GenerationOutput("private", List.of(), 1000, 500));
                assertThat(registry.get("smartcattle.ai.provider.cost.estimates").tag("status", "UNKNOWN").counter().count()).isEqualTo(1);
                assertThat(registry.find("smartcattle.ai.provider.cost.usd").counter()).isNull();
            } finally { registry.close(); }
        }
    }

    @Test void negativeOrAmbiguousPriceConfigurationIsRejected() {
        assertThatIllegalArgumentException().isThrownBy(() -> price("fixture-model", NOW.plusSeconds(60), new BigDecimal("-1"), BigDecimal.ONE));
        var price = price("fixture-model", NOW.plusSeconds(60), BigDecimal.ONE, BigDecimal.ONE);
        assertThatIllegalArgumentException().isThrownBy(() -> new AiPriceCatalogProperties(List.of(price, price)));
    }

    @Test void missingOutcomeAndNegativeUsageAreSanitized() {
        var registry = new SimpleMeterRegistry();
        try {
            observer(registry).record(Capability.INTENT, route, -1, null, new GenerationOutput("private", List.of(), -1, 3));
            assertThat(registry.get("smartcattle.ai.provider.attempts").tag("outcome", "INTERNAL").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.usage").tags("direction", "input", "status", "UNKNOWN").counter().count()).isEqualTo(1);
            assertThat(registry.find("smartcattle.ai.provider.tokens.input").counter()).isNull();
        } finally { registry.close(); }
    }

    @Test void routedFallbackTracksAdapterInvocationsAndClosedCircuit() {
        var registry = new SimpleMeterRegistry();
        var fallback = new Route(Provider.GEMINI, "fixture-fallback", Duration.ofSeconds(1), 1);
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route, fallback)), Duration.ofSeconds(2), true,
                (selected, request) -> {
                    if (selected.provider() == Provider.OPENAI) throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT);
                    return new GenerationOutput("valid", List.of(), 2, 3);
                }, observer(registry))) {
            assertThat(gateway.generate(new GenerationRequest(Capability.INTENT, "policy", "question", null, List.of()), GenerationOutput::text)).isEqualTo("valid");
            assertThat(registry.get("smartcattle.ai.provider.invocations").tag("provider", "OPENAI").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.invocations").tag("provider", "GEMINI").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.fallbacks").tag("provider", "GEMINI").counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.circuit.state").tag("provider", "OPENAI").gauge().value()).isZero();
        } finally { registry.close(); }
    }

    @Test void openCircuitAndDisabledFailoverDoNotCountProviderDispatch() {
        var registry = new SimpleMeterRegistry();
        var fallback = new Route(Provider.GEMINI, "fixture-fallback", Duration.ofSeconds(1), 1);
        var calls = new AtomicInteger();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route, fallback)), Duration.ofSeconds(2), false,
                (selected, request) -> { calls.incrementAndGet(); throw new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.UNKNOWN); }, observer(registry))) {
            var request = new GenerationRequest(Capability.INTENT, "policy", "question", null, List.of());
            for (int i = 0; i < 6; i++) assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(5);
            assertThat(registry.get("smartcattle.ai.provider.invocations").tag("provider", "OPENAI").counter().count()).isEqualTo(5);
            assertThat(registry.get("smartcattle.ai.provider.circuit.state").tag("provider", "OPENAI").gauge().value()).isEqualTo(1);
            assertThat(registry.find("smartcattle.ai.provider.invocations").tag("provider", "GEMINI").counter()).isNull();
            assertThat(registry.find("smartcattle.ai.provider.fallbacks").counter()).isNull();
        } finally { registry.close(); }
    }

    @Test void failedTelemetryHooksNeverChangeRoutingOrResult() {
        AiAttemptObserver broken = new AiAttemptObserver() {
            @Override public void record(Capability capability, Route route, long elapsed, String outcome, GenerationOutput output) { throw new IllegalStateException("fixture"); }
            @Override public void dispatched(Capability capability, Route route) { throw new IllegalStateException("fixture"); }
            @Override public void fallback(Capability capability, Route route) { throw new IllegalStateException("fixture"); }
            @Override public void circuit(Capability capability, Route route, IntSupplier state) { throw new IllegalStateException("fixture"); }
        };
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), true,
                (selected, request) -> new GenerationOutput("valid", List.of(), null, null), broken)) {
            assertThat(gateway.generate(new GenerationRequest(Capability.INTENT, "policy", "question", null, List.of()), GenerationOutput::text)).isEqualTo("valid");
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    @ConfigurationPropertiesScan(basePackages = "com.smartcattle.core_service.integration.ai.gateway")
    static class ScannedPricing { }

    @Test void terminalFailureMetricsRecordClosedTagsWithoutIdentityOrSecrets() {
        var registry = new SimpleMeterRegistry();
        try {
            var observer = observer(registry);
            observer.terminalFailure(Capability.INTENT,
                    com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_RATE_LIMITED,
                    AiFailureEvidence.COMPLETE_NO_RESULT);
            observer.terminalFailure(CredentialSource.FARM, Capability.ACTION_DRAFT,
                    com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_CIRCUIT_OPEN,
                    AiFailureEvidence.NO_DISPATCH);
            assertThat(registry.get("smartcattle.ai.provider.terminal.failures")
                    .tags("capability", "INTENT", "error_code", "AI_PROVIDER_RATE_LIMITED", "evidence", "COMPLETE_NO_RESULT")
                    .counter().count()).isEqualTo(1);
            assertThat(registry.get("smartcattle.ai.provider.terminal.failures")
                    .tags("capability", "ACTION_DRAFT", "error_code", "AI_PROVIDER_CIRCUIT_OPEN",
                            "evidence", "NO_DISPATCH", "credential_source", "FARM")
                    .counter().count()).isEqualTo(1);
            assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags()).allSatisfy(tag ->
                    assertThat(tag.getKey()).isNotIn("farm_id", "user_id", "credential_id", "key", "prompt", "user", "farm", "client")));
        } finally { registry.close(); }
    }

    @Test void disabledGatewayDoesNotBindPricingOrRequireKeys() {
        new ApplicationContextRunner().withUserConfiguration(ScannedPricing.class, AiGatewayConfiguration.class)
                .withPropertyValues("app.ai.gateway.enabled=false", "app.ai.gateway.pricing.prices[0].input-usd-per-million=-1")
                .run(application -> assertThat(application).hasNotFailed().doesNotHaveBean(AiPriceCatalogProperties.class).doesNotHaveBean(AiGateway.class));
    }
}
