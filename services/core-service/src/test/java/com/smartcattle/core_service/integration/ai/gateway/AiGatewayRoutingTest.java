package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;

class AiGatewayRoutingTest {
    private final GenerationRequest request = new GenerationRequest(Capability.INTENT, "policy", "question", null, List.of());
    private Route primary() { return new Route(Provider.OPENAI, "configured-primary", Duration.ofMillis(200), 1); }
    private Route fallback() { return new Route(Provider.GEMINI, "configured-fallback", Duration.ofMillis(200), 1); }
    private GenerationOutput output(String text) { return new GenerationOutput(text, List.of(), null, null); }
    private RoutingAiGateway gateway(List<Route> routes, ProviderCall call) {
        return new RoutingAiGateway(Map.of(Capability.INTENT, routes), Duration.ofSeconds(1), true, call, AiAttemptObserver.noop());
    }

    @Test void primarySuccessDoesNotCallFallback() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> { calls.incrementAndGet(); return output("valid"); })) {
            assertThat(gateway.generate(request, GenerationOutput::text)).isEqualTo("valid");
            assertThat(calls).hasValue(1);
        }
    }

    @Test void retryableProviderFailureUsesOrderedFallback() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> {
            calls.incrementAndGet();
            if (route.provider() == Provider.OPENAI) throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT);
            return output("fallback");
        })) {
            assertThat(gateway.generate(request, GenerationOutput::text)).isEqualTo("fallback");
            assertThat(calls).hasValue(2);
        }
    }

    @Test void authenticationFailureDoesNotSilentlyFallback() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> {
            calls.incrementAndGet(); throw new GatewayAttemptFailure(FailureKind.AUTHENTICATION, AiFailureEvidence.COMPLETE_NO_RESULT);
        })) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(1);
        }
    }

    @Test void unsafeStructuredOutputCanFallbackButNotAnInvalidBusinessInput() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> output(route.provider().name()))) {
            String decoded = gateway.generate(request, result -> {
                calls.incrementAndGet();
                if (result.text().equals("OPENAI")) throw new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
                return "decoded";
            });
            assertThat(decoded).isEqualTo("decoded");
            assertThat(calls).hasValue(2);
        }
        calls.set(0);
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> { calls.incrementAndGet(); return output("valid"); })) {
            assertThatThrownBy(() -> gateway.generate(request, result -> {
                throw new AiProviderFailure(ErrorCode.INVALID_INPUT, AiFailureEvidence.NO_DISPATCH);
            })).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(1);
        }
    }

    @Test void unknownDispatchEvidenceSurvivesSubsequentNoDispatchFailure() {
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> {
            if (route.provider() == Provider.OPENAI) throw new GatewayAttemptFailure(FailureKind.TIMEOUT, AiFailureEvidence.UNKNOWN);
            throw new GatewayAttemptFailure(FailureKind.BUSY, AiFailureEvidence.NO_DISPATCH);
        })) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
        }
    }

    @Test void completedFailureSurvivesLaterNoDispatchFailure() {
        try (var gateway = gateway(List.of(primary(), fallback()), (route, input) -> {
            throw new GatewayAttemptFailure(FailureKind.BUSY, route.provider() == Provider.OPENAI
                    ? AiFailureEvidence.COMPLETE_NO_RESULT : AiFailureEvidence.NO_DISPATCH);
        })) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT));
        }
    }

    @Test void timeoutKeepsConcurrencyPermitUntilPhysicalCallExits() throws Exception {
        CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Route route = new Route(Provider.OPENAI, "slow", Duration.ofMillis(40), 1);
        try (var gateway = gateway(List.of(route), (ignored, input) -> {
            calls.incrementAndGet(); started.countDown();
            try { release.await(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
            return output("late");
        })) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
            assertThat(started.getCount()).isZero();
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(calls).hasValue(1);
            release.countDown();
        } finally { release.countDown(); }
    }

    @Test void disabledFailoverUsesOnlyPrimary() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(primary(), fallback())), Duration.ofSeconds(1), false,
                (route, input) -> { calls.incrementAndGet(); throw new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.COMPLETE_NO_RESULT); }, AiAttemptObserver.noop())) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(1);
        }
    }

    @Test void logicalTimeoutsOpenCircuitAndLateSuccessCannotResetIt() throws Exception {
        CountDownLatch release = new CountDownLatch(1), finished = new CountDownLatch(5);
        AtomicInteger calls = new AtomicInteger();
        Route route = new Route(Provider.OPENAI, "slow", Duration.ofSeconds(1), 8);
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)),
                Duration.ofMillis(50), false, (ignored, input) -> {
                    calls.incrementAndGet();
                    try { release.await(); } catch (InterruptedException error) { Thread.currentThread().interrupt(); }
                    finished.countDown();
                    return output("late");
                }, AiAttemptObserver.noop())) {
            for (int i = 0; i < 5; i++) {
                assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                        .isInstanceOfSatisfying(AiProviderFailure.class,
                                error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN));
            }
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            release.countDown();
            assertThat(finished.await(2, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            error -> assertThat(error.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(calls).hasValue(5);
        } finally { release.countDown(); }
    }

    @Test void invalidStructuredDecodeOpensOnlyTheFailingCapabilityCircuit() {
        AtomicInteger calls = new AtomicInteger();
        Route route = primary();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route),
                Capability.ADVICE, List.of(route)), Duration.ofSeconds(1), false,
                (ignored, input) -> { calls.incrementAndGet(); return output("invalid"); }, AiAttemptObserver.noop())) {
            for (int i = 0; i < 5; i++) assertThatThrownBy(() -> gateway.generate(request, value -> {
                throw new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
            })).isInstanceOf(AiProviderFailure.class);
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text)).isInstanceOf(AiProviderFailure.class);
            assertThat(calls).hasValue(5);
            String advice = gateway.generate(new GenerationRequest(Capability.ADVICE, "policy", "question", null, List.of()), GenerationOutput::text);
            assertThat(advice).isEqualTo("invalid");
            assertThat(calls).hasValue(6);
        }
    }

    @Test void unknownUsageIsNotInvented() {
        try (var gateway = gateway(List.of(primary()), (route, input) -> output("valid"))) {
            var result = gateway.generate(request, value -> value);
            assertThat(result.promptTokens()).isNull();
            assertThat(result.completionTokens()).isNull();
        }
    }

    @Test void rateLimitAndCircuitOpenProduceDistinctCodesAndClockedCooldown() {
        var clock = new MutableClock();
        var calls = new AtomicInteger();
        var probeSucceeds = new AtomicBoolean();
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(primary())), Duration.ofSeconds(1), false,
                (route, input) -> {
                    int call = calls.incrementAndGet();
                    if (probeSucceeds.get()) return output("recovered");
                    int hint = call == 5 ? 45 : call == 6 ? 9 : 12;
                    throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT, hint);
                }, AiAttemptObserver.noop(), clock)) {
            for (int i = 0; i < 4; i++) {
                assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                        .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                            assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_RATE_LIMITED);
                            assertThat(err.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                            assertThat(err.retryAfterSeconds()).isEqualTo(12);
                        });
            }
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_RATE_LIMITED);
                        assertThat(err.retryAfterSeconds()).isEqualTo(45);
                    });
            assertThat(calls).hasValue(5);

            // Circuit is OPEN at +0s -> zero calls, remaining cooldown 30s
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                        assertThat(err.retryAfterSeconds()).isEqualTo(30);
                    });
            clock.advance(17);
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                        assertThat(err.retryAfterSeconds()).isEqualTo(13);
                    });
            assertThat(calls).hasValue(5);

            // Advance past 30s -> HALF_OPEN single probe fails 429 -> re-OPEN with fresh 30s wait
            clock.advance(14);
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_RATE_LIMITED);
                        assertThat(err.retryAfterSeconds()).isEqualTo(9);
                    });
            assertThat(calls).hasValue(6);
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.retryAfterSeconds()).isEqualTo(30);
                    });

            // Advance past 30s -> HALF_OPEN probe succeeds -> CLOSED
            clock.advance(31);
            probeSucceeds.set(true);
            assertThat(gateway.generate(request, GenerationOutput::text)).isEqualTo("recovered");
            assertThat(calls).hasValue(7);
        }
    }

    @Test void mixedFallbackPreservesDispatchedEvidenceAndBudgetExpiryClearsStaleRetryAfter() {
        var clock = new MutableClock();
        // Route 1 RATE_LIMIT(COMPLETE_NO_RESULT, 20) -> Route 2 SERVER(UNKNOWN) preserves UNKNOWN & suppresses Retry-After
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(primary(), fallback())),
                Duration.ofSeconds(1), true, (route, input) -> {
                    if (route.provider() == Provider.OPENAI) {
                        throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT, 20);
                    }
                    throw new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.UNKNOWN);
                }, AiAttemptObserver.noop(), clock)) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
                        assertThat(err.retryAfterSeconds()).isNull();
                    });
        }
        // Keep OPENAI CLOSED (<50% in slidingWindowSize=10) while GEMINI receives 5 failures and OPENS at clock=0
        AtomicInteger step = new AtomicInteger();
        var failSteps = List.of(0, 4, 6, 8, 11);
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(primary(), fallback())),
                Duration.ofSeconds(1), true, (route, input) -> {
                    int n = step.get();
                    if (route.provider() == Provider.OPENAI) {
                        if (!failSteps.contains(n) && n < 12) return output("ok");
                        throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT, 20);
                    }
                    throw new GatewayAttemptFailure(FailureKind.SERVER, AiFailureEvidence.COMPLETE_NO_RESULT);
                }, AiAttemptObserver.noop(), clock)) {
            for (int i = 0; i < 12; i++) {
                step.set(i);
                if (failSteps.contains(i)) {
                    assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                            .isInstanceOf(AiProviderFailure.class);
                } else {
                    assertThat(gateway.generate(request, GenerationOutput::text)).isEqualTo("ok");
                }
            }
            // Step 12: OPENAI still CLOSED (4/10 = 40% < 50%) dispatches & hits RATE_LIMIT (COMPLETE_NO_RESULT); GEMINI is OPEN (NO_DISPATCH, 19s left)
            step.set(12);
            clock.advance(11);
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.AI_PROVIDER_CIRCUIT_OPEN);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                        assertThat(err.retryAfterSeconds()).isEqualTo(19);
                    });
        }
        // Overall deadline expires after Route 1 fails -> TIMEOUT / SERVICE_UNAVAILABLE with prior evidence retained and no Retry-After
        Route slowPrimary = new Route(Provider.OPENAI, "configured-primary", Duration.ofMillis(40), 1);
        try (var gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(slowPrimary, fallback())),
                Duration.ofMillis(35), true, (route, input) -> {
                    try { Thread.sleep(60); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                    throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT, 50);
                }, AiAttemptObserver.noop(), clock)) {
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                        assertThat(err.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                        assertThat(err.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
                        assertThat(err.retryAfterSeconds()).isNull();
                    });
        }
    }

    @Test void nonRateLimitOrCircuitFailuresNeverEmitRetryAfter() {
        for (FailureKind kind : List.of(FailureKind.SERVER, FailureKind.TIMEOUT, FailureKind.NETWORK,
                FailureKind.BUSY, FailureKind.STRUCTURED_OUTPUT, FailureKind.AUTHENTICATION, FailureKind.CONFIGURATION)) {
            try (var gateway = gateway(List.of(primary()), (route, input) -> {
                throw new GatewayAttemptFailure(kind, AiFailureEvidence.COMPLETE_NO_RESULT, 99);
            })) {
                assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                        .isInstanceOfSatisfying(AiProviderFailure.class, err -> {
                            assertThat(err.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                            assertThat(err.retryAfterSeconds()).isNull();
                        });
            }
        }
    }

    private static final class MutableClock extends Clock {
        private Instant time = Instant.parse("2026-10-14T00:00:00Z");
        void advance(long seconds) { time = time.plusSeconds(seconds); }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return time; }
    }
}
