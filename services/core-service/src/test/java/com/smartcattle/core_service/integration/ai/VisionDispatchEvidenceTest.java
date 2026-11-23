package com.smartcattle.core_service.integration.ai;

import com.sun.net.httpserver.HttpServer;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.smartcattle.core_service.integration.ai.VisionClientException.Reason.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisionDispatchEvidenceTest {
    private static final String SENTINEL = "private-vision-sentinel";
    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = SENTINEL;
    private volatile String mime = "application/json";
    private volatile boolean truncated;
    private volatile boolean chunked;
    private volatile CountDownLatch hold;
    private final CountDownLatch entered = new CountDownLatch(1);

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/ai/diagnose", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", mime);
            byte[] tail = hold == null ? new byte[0] : " ".repeat(100).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, chunked ? 0 : bytes.length + (truncated ? 100 : tail.length));
            try {
                exchange.getResponseBody().write(bytes);
                exchange.getResponseBody().flush();
                entered.countDown();
                if (hold != null) {
                    hold.await(3, TimeUnit.SECONDS);
                    exchange.getResponseBody().write(tail);
                }
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
    }

    @AfterEach void stop() {
        if (hold != null) hold.countDown();
        server.stop(0);
    }

    private HttpVisionClient client(boolean enabled) {
        VisionProperties config = new VisionProperties(enabled,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), SENTINEL,
                Duration.ofMillis(100), Duration.ofMillis(500), 1, 1024);
        return new HttpVisionClient(config, CircuitBreakerConfig.custom().slidingWindowSize(2)
                .minimumNumberOfCalls(2).failureRateThreshold(50).build());
    }

    private static Throwable diagnose(HttpVisionClient client, boolean async) {
        return catchThrowable(() -> {
            if (async) client.diagnoseAsync(new byte[]{1}, "image/png").join();
            else client.diagnose(new byte[]{1}, "image/png");
        });
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void localConfigAndInputRejectionIsNoDispatch(boolean async) {
        try (HttpVisionClient disabled = client(false); HttpVisionClient enabled = client(true)) {
            check(diagnose(disabled, async), NOT_CONFIGURED, AiFailureEvidence.NO_DISPATCH);
            Throwable failure = catchThrowable(() -> {
                if (async) enabled.diagnoseAsync(new byte[0], "image/png").join();
                else enabled.diagnose(new byte[0], "image/png");
            });
            check(failure, INVALID_INPUT, AiFailureEvidence.NO_DISPATCH);
            assertThat(calls.get()).isZero();
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void completeInvalidResponseIsUnknown(boolean async) {
        try (HttpVisionClient client = client(true)) {
            check(diagnose(client, async), INVALID_RESPONSE, AiFailureEvidence.UNKNOWN);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void remoteBusyIsCompleteButLocalCircuitRejectionIsNoDispatch(boolean async) {
        status = 429;
        try (HttpVisionClient client = client(true)) {
            check(diagnose(client, async), BUSY, AiFailureEvidence.COMPLETE_NO_RESULT);
            check(diagnose(client, async), BUSY, AiFailureEvidence.COMPLETE_NO_RESULT);
            check(diagnose(client, async), CIRCUIT_OPEN, AiFailureEvidence.NO_DISPATCH);
            assertThat(calls.get()).isEqualTo(2);
        }
    }

    @Test void localBulkheadRejectionIsNoDispatch() throws Exception {
        hold = new CountDownLatch(1);
        try (HttpVisionClient client = client(true)) {
            var pending = client.diagnoseAsync(new byte[]{1}, "image/png");
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            check(diagnose(client, false), BUSY, AiFailureEvidence.NO_DISPATCH);
            assertThat(calls.get()).isEqualTo(1);
            hold.countDown();
            check(catchThrowable(pending::join), INVALID_RESPONSE, AiFailureEvidence.UNKNOWN);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void headersThenTruncatedOrStalledBodyIsUnknown(boolean truncate) {
        truncated = truncate;
        if (!truncate) hold = new CountDownLatch(1);
        try (HttpVisionClient client = client(true)) {
            Throwable failure = diagnose(client, false);
            assertThat(failure).isInstanceOf(VisionClientException.class);
            assertThat(((VisionClientException) failure).evidence()).isEqualTo(AiFailureEvidence.UNKNOWN);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void declaredOrChunkedOversizedBodyIsUnknown(boolean chunks) {
        body = "x".repeat(1500);
        chunked = chunks;
        try (HttpVisionClient client = client(true)) {
            check(diagnose(client, false), INVALID_RESPONSE, AiFailureEvidence.UNKNOWN);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void shutdownDuringDispatchIsUnknownButClosedClientCannotDispatch() throws Exception {
        hold = new CountDownLatch(1);
        try (HttpVisionClient client = client(true)) {
            var pending = client.diagnoseAsync(new byte[]{1}, "image/png");
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            client.close();
            check(catchThrowable(pending::join), UNAVAILABLE, AiFailureEvidence.UNKNOWN);
            check(diagnose(client, true), UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void busyReasonDoesNotProveNoDispatch() {
        check(new VisionClientException(BUSY), BUSY, AiFailureEvidence.UNKNOWN);
    }

    @ParameterizedTest
    @CsvSource({"400, INVALID_INPUT", "401, UPSTREAM_AUTH_FAILED", "403, UPSTREAM_AUTH_FAILED",
            "413, INVALID_INPUT", "415, INVALID_INPUT", "422, INVALID_RESPONSE", "500, UNAVAILABLE",
            "503, UNAVAILABLE"})
    void completeHttpFailurePreservesPublicReason(int code, VisionClientException.Reason expected) {
        status = code;
        try (HttpVisionClient client = client(true)) {
            check(diagnose(client, true), expected,
                code == 422 || code >= 500 ? AiFailureEvidence.UNKNOWN : AiFailureEvidence.COMPLETE_NO_RESULT);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void validBodyWithWrongMimeIsUnknown() {
        body = HttpVisionClientTest.SUCCESS;
        mime = "text/plain";
        try (HttpVisionClient client = client(true)) {
            check(diagnose(client, false), INVALID_RESPONSE, AiFailureEvidence.UNKNOWN);
            assertThat(calls.get()).isEqualTo(1);
        }
    }

    @Test void interruptIsUnknownAndPreservesInterruptFlag() throws Exception {
        hold = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Boolean> interrupted = new AtomicReference<>(false);
        try (HttpVisionClient client = client(true)) {
            Thread worker = Thread.ofPlatform().start(() -> {
                failure.set(diagnose(client, false));
                interrupted.set(Thread.currentThread().isInterrupted());
            });
            try {
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                worker.interrupt();
                worker.join(2000);
                assertThat(worker.isAlive()).isFalse();
                check(failure.get(), UNAVAILABLE, AiFailureEvidence.UNKNOWN);
                assertThat(interrupted.get()).isTrue();
                assertThat(calls.get()).isEqualTo(1);
            } finally {
                hold.countDown();
                worker.interrupt();
                worker.join(2000);
            }
        }
    }

    private static void check(Throwable failure, VisionClientException.Reason reason, AiFailureEvidence evidence) {
        if (failure instanceof CompletionException) failure = failure.getCause();
        assertThat(failure).isInstanceOf(VisionClientException.class);
        VisionClientException known = (VisionClientException) failure;
        assertThat(known.reason()).isEqualTo(reason);
        assertThat(known.evidence()).isEqualTo(evidence);
        assertThat(known.getCause()).isNull();
        assertThat(known.getSuppressed()).isEmpty();
        assertTrue(!known.getMessage().contains(SENTINEL), "Provider details must remain private");
    }
}
