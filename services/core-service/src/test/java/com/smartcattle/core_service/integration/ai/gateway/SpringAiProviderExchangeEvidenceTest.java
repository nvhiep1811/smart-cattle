package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/** D02 transport invariant ports: current Spring AI Gemini SDK against loopback only, never a live provider. */
class SpringAiProviderExchangeEvidenceTest {
    private final Route route = new Route(Provider.GEMINI, "fixture-model", Duration.ofSeconds(5), 1);
    private final GenerationRequest request = new GenerationRequest(Capability.INTENT,
            "Return JSON only", "PRIVATE_SYNTHETIC_PROMPT", null, List.of());

    @Test void headersThenStalledBodyKeepsUnknownEvidenceWithoutRetryOrEarlyPermitRelease() throws Exception {
        try (var fixture = new Fixture(); var models = models(fixture, "fixture-only-key");
             var gateway = gateway(models, Duration.ofSeconds(1))) {
            assertUnknown(catchThrowable(() -> gateway.generate(request, GenerationOutput::text)));
            assertThat(fixture.headers.getCount()).as("actual SDK request reached the stalled loopback body").isZero();
            assertThatThrownBy(() -> gateway.generate(request, GenerationOutput::text))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(fixture.calls).hasValue(1);
            fixture.release.countDown();
        }
    }

    @Test void interruptingSdkBackedGatewayPreservesInterruptFlagAndUnknownEvidence() throws Exception {
        try (var fixture = new Fixture(); var models = models(fixture, "fixture-only-key");
             var gateway = gateway(models, Duration.ofSeconds(6))) {
            AtomicReference<Throwable> failure = new AtomicReference<>();
            AtomicBoolean interrupted = new AtomicBoolean();
            Thread worker = Thread.ofPlatform().start(() -> {
                failure.set(catchThrowable(() -> gateway.generate(request, GenerationOutput::text)));
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            try {
                assertThat(fixture.headers.await(3, TimeUnit.SECONDS)).isTrue();
                worker.interrupt();
                worker.join(2000);
                assertThat(worker.isAlive()).isFalse();
                assertThat(interrupted).isTrue();
                assertUnknown(failure.get());
                assertThat(fixture.calls).hasValue(1);
            } finally {
                fixture.release.countDown();
                worker.interrupt();
                worker.join(2000);
            }
        }
    }

    @Test void closedSdkClientsRejectNewDispatchAndCloseIsIdempotent() throws Exception {
        try (var fixture = new Fixture(); var models = models(fixture, "fixture-only-key")) {
            models.close();
            models.close();
            assertThatThrownBy(() -> models.call(route, request))
                    .isInstanceOfSatisfying(GatewayAttemptFailure.class, failure -> {
                        assertThat(failure.kind()).isEqualTo(FailureKind.CONFIGURATION);
                        assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                    });
            assertThat(fixture.calls).hasValue(0);
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void locallyMalformedCredentialMustKeepNoDispatchEvidenceForQuotaSafety(Provider provider) throws Exception {
        try (var fixture = new Fixture()) {
            Route selected = new Route(provider, route.model(), route.timeout(), route.maxConcurrentCalls());
            assertThatThrownBy(() -> {
                // Construction itself must reject: never invoke call() and infer evidence from an SDK error.
                try (var ignored = new SpringAiProviderModels(value -> "invalid\nPRIVATE_KEY", List.of(selected),
                        Map.of(provider, "http://127.0.0.1:" + fixture.server.getAddress().getPort()))) { }
            }).isInstanceOfSatisfying(GatewayAttemptFailure.class, failure -> {
                assertThat(failure.kind()).isEqualTo(FailureKind.CONFIGURATION);
                assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH);
                assertThat(failure.getMessage()).doesNotContain("PRIVATE");
                assertThat(failure.getCause()).isNull();
                assertThat(failure.getSuppressed()).isEmpty();
            });
            assertThat(fixture.calls).hasValue(0);
        }
    }

    private SpringAiProviderModels models(Fixture fixture, String key) {
        return new SpringAiProviderModels(provider -> key, List.of(route),
                Map.of(Provider.GEMINI, "http://127.0.0.1:" + fixture.server.getAddress().getPort()));
    }

    private RoutingAiGateway gateway(SpringAiProviderModels models, Duration budget) {
        return new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route)), budget, false, models, AiAttemptObserver.noop());
    }

    private void assertUnknown(Throwable thrown) {
        assertThat(thrown).isInstanceOfSatisfying(AiProviderFailure.class, failure -> {
            assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
            assertThat(failure.getCause()).isNull();
            assertThat(failure.getSuppressed()).isEmpty();
            assertThat(failure.getMessage()).doesNotContain("PRIVATE");
        });
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        private final CountDownLatch headers = new CountDownLatch(1);
        private final CountDownLatch release = new CountDownLatch(1);
        private final AtomicInteger calls = new AtomicInteger();

        Fixture() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(workers);
            server.createContext("/", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().write('{');
                    exchange.getResponseBody().flush();
                    headers.countDown();
                    try { release.await(8, TimeUnit.SECONDS); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                }
            });
            server.start();
        }

        @Override public void close() throws Exception {
            release.countDown();
            server.stop(0);
            workers.shutdownNow();
            assertThat(workers.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
        }
    }
}
