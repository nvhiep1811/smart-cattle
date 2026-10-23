package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiHttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiDispatchEvidenceTest {
    private static final String SENTINEL = "private-test-sentinel";
    private HttpServer server;
    private HttpClient http;
    private URI endpoint;
    private final AtomicInteger calls = new AtomicInteger();
    private volatile int status = 200;
    private volatile String body = SENTINEL;
    private volatile boolean truncated;
    private volatile CountDownLatch hold;
    private final CountDownLatch entered = new CountDownLatch(1);

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/generate", exchange -> {
            calls.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            byte[] tail = hold == null ? new byte[0] : " ".repeat(100).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length + (truncated ? 100 : tail.length));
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
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).build();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/generate");
    }

    @AfterEach void stop() {
        if (hold != null) hold.countDown();
        server.stop(0);
        http.shutdownNow();
    }

    private Supplier<?> planner(boolean draft, String key, String content) {
        ObjectMapper json = new ObjectMapper();
        if (draft) {
            GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(json,
                    new GeminiActionDraftDecoder(), key, "test-model", http, endpoint);
            return () -> planner.plan(content);
        }
        GeminiIntentPlanner planner = new GeminiIntentPlanner(json,
                new GeminiIntentDecoder(json), key, "test-model", http, endpoint);
        return () -> planner.plan(content);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void localConfigRejectionIsNoDispatch(boolean draft) {
        check(catchThrowable(planner(draft, "", "Find cattle")::get),
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
        assertThat(calls.get()).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void localInputRejectionIsNoDispatch(boolean draft) {
        check(catchThrowable(planner(draft, SENTINEL, " ")::get),
                ErrorCode.INVALID_INPUT, AiFailureEvidence.NO_DISPATCH);
        assertThat(calls.get()).isZero();
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void completeInvalidResponseIsNoResult(boolean draft) {
        check(catchThrowable(planner(draft, SENTINEL, "Find cattle")::get),
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.COMPLETE_NO_RESULT);
        assertThat(calls.get()).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void remoteRateLimitIsCompleteButLocalCircuitRejectionIsNoDispatch(boolean draft) {
        status = 429;
        Supplier<?> request = planner(draft, SENTINEL, "Find cattle");
        for (int i = 0; i < 5; i++) {
            check(catchThrowable(request::get), ErrorCode.SERVICE_UNAVAILABLE,
                    AiFailureEvidence.COMPLETE_NO_RESULT);
        }
        assertThat(calls.get()).isEqualTo(5);
        check(catchThrowable(request::get), ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.NO_DISPATCH);
        assertThat(calls.get()).isEqualTo(5);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void oversizedAbortedBodyIsUnknown(boolean draft) {
        body = "x".repeat(70000);
        check(catchThrowable(planner(draft, SENTINEL, "Find cattle")::get),
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN);
        assertThat(calls.get()).isEqualTo(1);
    }

    @ParameterizedTest @ValueSource(booleans = {false, true})
    void headersThenTruncatedOrStalledBodyIsUnknown(boolean truncate) {
        truncated = truncate;
        if (!truncate) hold = new CountDownLatch(1);
        check(catchThrowable(() -> new GeminiHttpExchange(http).send(
                HttpRequest.newBuilder(endpoint).timeout(Duration.ofMillis(250)).GET().build(), 65536)),
                ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN);
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void interruptIsUnknownAndPreservesInterruptFlag() throws Exception {
        hold = new CountDownLatch(1);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        AtomicReference<Boolean> interrupted = new AtomicReference<>(false);
        Thread worker = Thread.ofPlatform().start(() -> {
            failure.set(catchThrowable(() -> new GeminiHttpExchange(http).send(
                    HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(2)).GET().build(), 65536)));
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        try {
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            worker.interrupt();
            worker.join(2000);
            assertThat(worker.isAlive()).isFalse();
            check(failure.get(), ErrorCode.SERVICE_UNAVAILABLE, AiFailureEvidence.UNKNOWN);
            assertThat(interrupted.get()).isTrue();
        } finally {
            hold.countDown();
            worker.interrupt();
            worker.join(2000);
        }
    }

    private static void check(Throwable failure, ErrorCode code, AiFailureEvidence evidence) {
        assertThat(failure).isInstanceOf(AiProviderFailure.class);
        AiProviderFailure known = (AiProviderFailure) failure;
        assertThat(known.getErrorCode()).isEqualTo(code);
        assertThat(known.evidence()).isEqualTo(evidence);
        assertThat(known.getCause()).isNull();
        assertThat(known.getSuppressed()).isEmpty();
        assertTrue(!known.getMessage().contains(SENTINEL), "Provider details must remain private");
        assertThat(known).isInstanceOf(AppException.class);
    }
}
