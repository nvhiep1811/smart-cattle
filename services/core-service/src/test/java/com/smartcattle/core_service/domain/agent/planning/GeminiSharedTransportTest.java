package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gemini.GeminiTransport;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiSharedTransportTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2})
    void combinedAdaptersHoldOneSharedLimitUntilCompleteBody(int rejectedAdapter) throws Exception {
        CountDownLatch headers = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger dispatched = new AtomicInteger();
        var workers = Executors.newFixedThreadPool(2);
        var serverWorkers = Executors.newCachedThreadPool();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(serverWorkers);
        server.createContext("/generate", exchange -> {
            String payload = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            dispatched.incrementAndGet();
            String response = payload.contains("functionDeclarations")
                    ? "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"functionCall\":{\"name\":\"no_action\",\"args\":{\"reason\":\"UNSUPPORTED\"}}}]}}]}"
                    : GeminiAdviceDecoderTest.wrap(payload.contains("Express short reference-only")
                        ? "{\"paragraphs\":[\"Review recorded observations before drawing conclusions.\"],\"factIds\":[],\"guidanceCodes\":[]}"
                        : "{\"kind\":\"UNSUPPORTED\",\"toolName\":\"none\",\"arguments\":{}}");
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try {
                exchange.getResponseBody().write(bytes[0]);
                exchange.getResponseBody().flush();
                headers.countDown();
                release.await(5, TimeUnit.SECONDS);
                exchange.getResponseBody().write(bytes, 1, bytes.length - 1);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally { exchange.close(); }
        });
        server.start();
        try (HttpClient http = HttpClient.newHttpClient();
             GeminiTransport transport = new GeminiTransport(http,
                     URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/generate"),
                     "test-key", "test-model", Duration.ofSeconds(3), 2, false)) {
            ObjectMapper json = new ObjectMapper();
            var intent = new GeminiIntentPlanner(json, new GeminiIntentDecoder(json), transport);
            var draft = new GeminiActionDraftPlanner(json, new GeminiActionDraftDecoder(), transport);
            var advice = new GeminiAdviceGenerator(new AgentAdviceGrounding(), new GeminiAdviceDecoder(), transport);
            List<Supplier<?>> calls = List.of(() -> intent.plan("Find cattle"), () -> draft.plan("Find cattle"),
                    () -> advice.generate(new AdviceRequest("Explain care", "en", new AgentAdviceGrounding().general())));
            var first = workers.submit(calls.get((rejectedAdapter + 1) % 3)::get);
            var second = workers.submit(calls.get((rejectedAdapter + 2) % 3)::get);
            assertThat(headers.await(3, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(calls.get(rejectedAdapter)::get).isInstanceOfSatisfying(AiProviderFailure.class,
                    failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(dispatched.get()).isEqualTo(2);
            // Closing an injected adapter must not close the provider owned by the application.
            advice.close();
            release.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS)).isNotNull();
            assertThat(second.get(3, TimeUnit.SECONDS)).isNotNull();
            assertThat(calls.get(rejectedAdapter).get()).isNotNull();
            assertThat(dispatched.get()).isEqualTo(3);
        } finally {
            release.countDown();
            workers.shutdownNow(); server.stop(0); serverWorkers.shutdownNow();
            assertThat(workers.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
            assertThat(serverWorkers.awaitTermination(3, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void invalidCredentialsFailBeforeDispatchEvenWithSharedTransport() {
        try (HttpClient http = HttpClient.newHttpClient();
             GeminiTransport transport = new GeminiTransport(http, URI.create("http://127.0.0.1:1/generate"),
                     "invalid\nkey", "test-model", Duration.ofMillis(100), 1, false)) {
            assertThatThrownBy(() -> transport.generate("{}", 32768, body -> body))
                    .isInstanceOfSatisfying(AiProviderFailure.class,
                            failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
        }
    }
}
