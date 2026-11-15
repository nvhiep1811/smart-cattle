package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.domain.ai_settings.dto.FarmAiDtos.Mode;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;

class AiProviderModelRegistryTest {
    private final Route route = new Route(Provider.OPENAI, "fixture-model", Duration.ofSeconds(1), 4);
    private final GenerationRequest request = new GenerationRequest(Capability.INTENT, "system", "question", null, List.of());
    @Test void slowFinalAuthorizationCannotDispatchAfterLogicalTimeout() throws Exception {
        var context = AiHybridRoutingTest.context(Mode.BYOK);
        var route = new Route(Provider.OPENAI, "fixture-model", Duration.ofMillis(200), 1);
        var validations = new AtomicInteger(); var calls = new AtomicInteger();
        var validating = new CountDownLatch(1); var release = new CountDownLatch(1); var closed = new CountDownLatch(1);
        try (var registry = new AiProviderModelRegistry((ctx, attempt) -> new AiProviderModelRegistry.Model() {
            @Override public GenerationOutput call(Route selected, GenerationRequest input) { calls.incrementAndGet(); return new GenerationOutput("ok", List.of(), null, null); }
            @Override public void close() { closed.countDown(); }
        }, (ctx, reference) -> {
            if (validations.incrementAndGet() == 2) {
                validating.countDown();
                try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("fixture release missing"); }
                catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
            }
        }, Clock.systemUTC(), 128);
             var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(1), false, registry, AiAttemptObserver.noop())) {
            try {
                assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
                assertThat(validating.getCount()).isZero();
                registry.close(); release.countDown();
                assertThat(closed.await(3, TimeUnit.SECONDS)).isTrue();
                assertThat(calls).hasValue(0);
            } finally { release.countDown(); }
        }
    }
    @Test void farmCircuitNeverPoisonsAnotherFarmOrThePlatformCircuit() {
        var failing = AiHybridRoutingTest.context(Mode.BYOK); var healthy = AiHybridRoutingTest.context(Mode.BYOK);
        var calls = new AtomicInteger();
        try (var registry = new AiProviderModelRegistry((context, a) -> new AiProviderModelRegistry.Model() {
            @Override public GenerationOutput call(Route r, GenerationRequest input) {
                calls.incrementAndGet();
                if (context.farmId().equals(failing.farmId())) throw new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.COMPLETE_NO_RESULT);
                return new GenerationOutput("ok", List.of(), null, null);
            }
            @Override public void close() { }
        }, (context, ref) -> { }, Clock.systemUTC(), 128);
             var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), false, registry, AiAttemptObserver.noop())) {
            for (int i = 0; i < 6; i++) assertThatThrownBy(() -> gateway.generate(failing, request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(5);
            assertThat(gateway.generate(healthy, request, GenerationOutput::text)).isEqualTo("ok");
            assertThat(calls).hasValue(6);
        }
    }
    @Test void logicalTimeoutSurvivesLateSuccessAndPhysicalLeasesStayHeld() throws Exception {
        var failing = AiHybridRoutingTest.context(Mode.BYOK); var healthy = AiHybridRoutingTest.context(Mode.BYOK);
        var route = new Route(Provider.OPENAI, "fixture-model", Duration.ofMillis(200), 8);
        var calls = new AtomicInteger(); var release = new CountDownLatch(1); var finished = new CountDownLatch(5);
        try (var registry = new AiProviderModelRegistry((context, a) -> new AiProviderModelRegistry.Model() {
            @Override public GenerationOutput call(Route r, GenerationRequest input) {
                calls.incrementAndGet();
                if (context.farmId().equals(failing.farmId())) {
                    try { if (!release.await(10, TimeUnit.SECONDS)) throw new AssertionError("fixture release missing"); }
                    catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
                    finally { finished.countDown(); }
                }
                return new GenerationOutput("ok", List.of(), null, null);
            }
            @Override public void close() { }
        }, (context, ref) -> { }, Clock.systemUTC(), 128);
             var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), Duration.ofSeconds(2), false, registry, AiAttemptObserver.noop())) {
            try {
                for (int i = 0; i < 5; i++) assertThatThrownBy(() -> gateway.generate(failing, request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
                assertThat(calls).hasValue(5);
                assertThatThrownBy(() -> gateway.generate(failing, request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
                release.countDown(); assertThat(finished.await(3, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> gateway.generate(failing, request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
                assertThat(calls).hasValue(5);
                assertThat(gateway.generate(healthy, request, GenerationOutput::text)).isEqualTo("ok");
            } finally { release.countDown(); }
        }
    }
    private AiRoutePlan.Attempt attempt(AiInvocationContext context) { return new AiRoutePlan(Map.of(Capability.INTENT, List.of(route))).plan(context, Capability.INTENT).getFirst(); }
    private AiProviderModelRegistry.Model model(AtomicInteger closed) {
        return new AiProviderModelRegistry.Model() {
            @Override public GenerationOutput call(Route r, GenerationRequest input) { return new GenerationOutput("ok", List.of(), null, null); }
            @Override public void close() { closed.incrementAndGet(); }
        };
    }
    @Test void capacityIsHardAndClosingLeaseIsIdempotentWhileIdleCanBeEvicted() {
        var closed = new AtomicInteger(); var leases = new ArrayList<AiProviderModelRegistry.Lease>();
        try (var registry = new AiProviderModelRegistry((ctx, a) -> model(closed), (ctx, ref) -> { }, Clock.systemUTC(), 128)) {
            for (int i = 0; i < 128; i++) { var context = AiHybridRoutingTest.context(Mode.BYOK); leases.add(registry.acquire(context, attempt(context))); }
            var next = AiHybridRoutingTest.context(Mode.BYOK);
            assertThatThrownBy(() -> registry.acquire(next, attempt(next))).isInstanceOf(GatewayAttemptFailure.class);
            leases.getFirst().close(); leases.getFirst().close();
            try (var extra = registry.acquire(next, attempt(next))) { assertThat(closed).hasValue(1); }
            leases.forEach(AiProviderModelRegistry.Lease::close);
        }
        assertThat(closed).hasValue(129);
    }
    @Test void expiryNeverClosesClientUnderAnActiveLeaseAndRetiringStillConsumesCapacity() {
        var closed = new AtomicInteger(); var clock = new MutableClock();
        try (var registry = new AiProviderModelRegistry((ctx, a) -> model(closed), (ctx, ref) -> { }, clock, 1)) {
            var context = AiHybridRoutingTest.context(Mode.BYOK); var lease = registry.acquire(context, attempt(context));
            clock.time = clock.time.plusSeconds(301);
            assertThatThrownBy(() -> registry.acquire(context, attempt(context))).isInstanceOf(GatewayAttemptFailure.class);
            assertThat(closed).hasValue(0);
            lease.close(); assertThat(closed).hasValue(1);
            try (var replacement = registry.acquire(context, attempt(context))) { assertThat(closed).hasValue(1); }
        }
        assertThat(closed).hasValue(2);
    }
    @Test void revocationCheckRunsBeforeEvenACacheHitAndShutdownPreservesInflightModel() {
        var closed = new AtomicInteger(); var allowed = new AtomicInteger(1);
        var registry = new AiProviderModelRegistry((ctx, a) -> model(closed), (ctx, ref) -> {
            if (allowed.get() == 0) throw new IllegalStateException("revoked");
        }, Clock.systemUTC(), 128);
        var context = AiHybridRoutingTest.context(Mode.BYOK); var lease = registry.acquire(context, attempt(context));
        allowed.set(0); assertThatThrownBy(() -> registry.acquire(context, attempt(context))).hasMessage("revoked");
        registry.close(); assertThat(closed).hasValue(0); lease.close(); assertThat(closed).hasValue(1);
        assertThatThrownBy(() -> registry.acquire(context, attempt(context))).isInstanceOf(RuntimeException.class);
    }
    @Test void farmCircuitOpenTracksPerCapabilityCooldownReopenResetAndEviction() {
        var closed = new AtomicInteger();
        var clock = new MutableClock();
        var failIntent = new AtomicInteger(1);
        try (var registry = new AiProviderModelRegistry((ctx, a) -> new AiProviderModelRegistry.Model() {
            @Override public GenerationOutput call(Route r, GenerationRequest input) {
                if (input.capability() == Capability.INTENT && failIntent.get() > 0) {
                    throw failIntent.get() == 2
                            ? new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT, 8)
                            : new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.COMPLETE_NO_RESULT);
                }
                return new GenerationOutput("ok", List.of(), null, null);
            }
            @Override public void close() { closed.incrementAndGet(); }
        }, (ctx, ref) -> { }, clock, 1);
             var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route), Capability.ADVICE, List.of(route)),
                     Duration.ofSeconds(2), false, registry, AiAttemptObserver.noop(), clock)) {
            var context = AiHybridRoutingTest.context(Mode.BYOK);
            var adviceReq = new GenerationRequest(Capability.ADVICE, "policy", "question", null, List.of());
            for (int i = 0; i < 5; i++) {
                assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text))
                        .isInstanceOf(AiProviderFailure.class);
            }
            // ADVICE on same BYOK entry stays CLOSED
            assertThat(gateway.generate(context, adviceReq, GenerationOutput::text)).isEqualTo("ok");

            // INTENT is OPEN at +0s (30s) and +19s (11s)
            assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                        assertThat(err.retryAfterSeconds()).isEqualTo(30);
                    });
            clock.time = clock.time.plusSeconds(19);
            assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.retryAfterSeconds()).isEqualTo(11);
                    });

            // Advance past 30s -> HALF_OPEN single probe fails RATE_LIMIT -> re-OPENS cleanly with fresh 30s window
            clock.time = clock.time.plusSeconds(12);
            failIntent.set(2);
            assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_RATE_LIMITED);
                        assertThat(err.retryAfterSeconds()).isEqualTo(8);
                    });
            assertThatThrownBy(() -> gateway.generate(context, request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(com.smartcattle.core_service.common.exception.ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.retryAfterSeconds()).isEqualTo(30);
                    });

            // Advance +31s past reopen + 300s idle window -> eviction closes and cleans up
            clock.time = clock.time.plusSeconds(31);
            failIntent.set(0);
            assertThat(gateway.generate(context, request, GenerationOutput::text)).isEqualTo("ok");
            clock.time = clock.time.plusSeconds(301);
            var other = AiHybridRoutingTest.context(Mode.BYOK);
            try (var replaced = registry.acquire(other, attempt(other))) {
                assertThat(closed).hasValue(1);
            }
        }
        assertThat(closed).hasValue(2);
    }

    private static final class MutableClock extends Clock {
        private Instant time = Instant.parse("2026-01-01T00:00:00Z");
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return time; }
    }
}
