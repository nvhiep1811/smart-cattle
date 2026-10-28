package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceGenerator;

import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.*;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.List;
import java.util.Set;
import java.time.Instant;
import java.util.stream.IntStream;
import static org.assertj.core.api.Assertions.*;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class GeminiAdviceGeneratorTest {
    private final AdviceRequest request = new AdviceRequest("Explain care limits", "en", new AgentAdviceGrounding().general());
    private static final String SAFE = "{\"paragraphs\":[\"Review recorded observations before drawing conclusions.\"],\"factIds\":[],\"guidanceCodes\":[]}";

    @Test
    void sendsOnlyPrivateFieldFreeGroundingOnce() throws Exception {
        AtomicInteger calls = new AtomicInteger(); AtomicReference<String> body = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/advice", exchange -> {
            calls.incrementAndGet(); body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = GeminiAdviceDecoderTest.wrap(SAFE).getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length); exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            var generator = generator(http, server);
            assertThatCode(() -> generator.generate(request)).doesNotThrowAnyException();
            assertThat(calls.get()).isEqualTo(1);
            var captured = JsonMapper.builder().build().readTree(body.get());
            assertThat(captured.at("/generationConfig/responseFormat/text/mimeType").asString()).isEqualTo("APPLICATION_JSON");
            assertThat(captured.at("/contents/0/parts/0/text").asString()).contains("GENERAL", "Explain care limits").doesNotContain("source", "test-key");
        } finally { server.stop(0); }
    }

    @Test
    void quotaFailuresNeverRetryAndOpenOnlyGeneratorCircuit() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/advice", exchange -> { calls.incrementAndGet(); exchange.sendResponseHeaders(429, -1); exchange.close(); });
        server.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            var generator = generator(http, server);
            for (int i = 0; i < 5; i++) assertThatThrownBy(() -> generator.generate(request)).isInstanceOfSatisfying(
                    AiProviderFailure.class, failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT));
            assertThatThrownBy(() -> generator.generate(request)).isInstanceOfSatisfying(AiProviderFailure.class,
                    failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(calls.get()).isEqualTo(5);
        } finally { server.stop(0); }
    }

    @Test
    void malformedNonStopAndOversizeResponsesFailClosedWithoutRetry() throws Exception {
        for (String response : List.of("{}", GeminiAdviceDecoderTest.wrap(SAFE).replace("STOP", "MAX_TOKENS"), "x".repeat(65537))) {
            AtomicInteger calls = new AtomicInteger();
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/advice", exchange -> {
                calls.incrementAndGet(); byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                try { exchange.sendResponseHeaders(200, 0); exchange.getResponseBody().write(bytes); }
                finally { exchange.close(); }
            }); server.start();
            try (HttpClient http = HttpClient.newHttpClient()) {
                var generator = generator(http, server);
                assertThatThrownBy(() -> generator.generate(request)).isInstanceOf(AiProviderFailure.class);
                assertThat(calls.get()).isEqualTo(1);
            } finally { server.stop(0); }
        }
    }

    @Test
    void declaredOversizeIsRejectedBeforeBodyAndUtf8GroundingBeforeDispatch() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/advice", exchange -> { calls.incrementAndGet(); exchange.sendResponseHeaders(200, 100000); exchange.close(); });
        server.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            var generator = generator(http, server);
            assertTimeoutPreemptively(Duration.ofSeconds(3), () -> assertThatThrownBy(() -> generator.generate(request)).isInstanceOf(AiProviderFailure.class));
            var facts = IntStream.rangeClosed(1, 30).mapToObj(i -> new Fact("F"+i, "status", "Trạng thái", "ế".repeat(160), null, null)).toList();
            var context = new Grounding(ContextStatus.RECORDED, "barn.get", Instant.EPOCH, facts, List.of(), false, List.of("REFERENCE_ONLY"), Set.of());
            assertThatThrownBy(() -> generator.generate(new AdviceRequest("Explain", "vi", context))).isInstanceOfSatisfying(
                    AiProviderFailure.class, failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
            assertThat(calls.get()).isEqualTo(1);
        } finally { server.stop(0); }
    }

    @Test
    void streamingBodyStallIsCancelledWithoutRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newCachedThreadPool(); server.setExecutor(executor);
        server.createContext("/advice", exchange -> {
            calls.incrementAndGet(); exchange.sendResponseHeaders(200, 0);
            try { exchange.getResponseBody().write('{'); exchange.getResponseBody().flush(); Thread.sleep(15000); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        }); server.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            var generator = generator(http, server);
            assertTimeoutPreemptively(Duration.ofSeconds(12), () -> assertThatThrownBy(() -> generator.generate(request))
                    .isInstanceOfSatisfying(AiProviderFailure.class, failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.UNKNOWN)));
            assertThat(calls.get()).isEqualTo(1);
        } finally { server.stop(0); executor.shutdownNow(); }
    }

    private GeminiAdviceGenerator generator(HttpClient http, HttpServer server) {
        return new GeminiAdviceGenerator(new AgentAdviceGrounding(), new GeminiAdviceDecoder(), "test-key", "test-model",
                http, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/advice"));
    }

    @Test void invalidHeaderIsTypedNoDispatch() {
        try (HttpClient http = HttpClient.newHttpClient()) {
            var generator = new GeminiAdviceGenerator(new AgentAdviceGrounding(), new GeminiAdviceDecoder(),
                    "invalid\nkey", "test-model", http, URI.create("http://127.0.0.1:1/advice"));
            assertThatThrownBy(() -> generator.generate(request)).isInstanceOfSatisfying(AiProviderFailure.class,
                    failure -> assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.NO_DISPATCH));
        }
    }

    @Test void ownedHttpClientHasAnExplicitShutdown() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            Object generator = new GeminiAdviceGenerator(new AgentAdviceGrounding(), new GeminiAdviceDecoder(),
                    "fake-key", "test-model", http, URI.create("http://127.0.0.1:1/advice"));
            assertThat(generator).isInstanceOf(AutoCloseable.class);
            ((AutoCloseable) generator).close();
            assertThat(http.isTerminated()).isTrue();
        }
    }
}
