package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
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
}
