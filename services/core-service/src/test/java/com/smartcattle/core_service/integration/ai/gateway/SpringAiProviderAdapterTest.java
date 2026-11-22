package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.sun.net.httpserver.HttpServer;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;

/** Every official adapter hits a loopback HTTP fixture; no real credential/provider is used. */
@Isolated("Tests temporarily change the JVM default proxy selector")
class SpringAiProviderAdapterTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String FAKE_KEY = "fixture-only-never-a-live-key";
    private GenerationRequest request(boolean draft) {
        return new GenerationRequest(draft ? Capability.ACTION_DRAFT : Capability.INTENT, "Return one JSON object only", "question", draft ? null : "{\"type\":\"object\"}",
                draft ? List.of(new FunctionDeclaration("no_action", "Do not execute", "{\"type\":\"object\",\"properties\":{\"reason\":{\"type\":\"string\"}}}")) : List.of());
    }
    private PlatformCredentialResolver credentials() {
        return new PlatformCredentialResolver(new MockEnvironment().withProperty("OPENAI_API_KEY", FAKE_KEY)
                .withProperty("ANTHROPIC_API_KEY", FAKE_KEY).withProperty("GEMINI_API_KEY", FAKE_KEY).withProperty("DEEPSEEK_API_KEY", FAKE_KEY));
    }
    @ParameterizedTest @EnumSource(Provider.class)
    void credentialSpecificClientsDoNotReuseAnotherFarmKey(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, success(provider, false, "stop"))) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            for (String key : List.of("farm-a-fixture-only-key", "farm-b-fixture-only-key")) {
                try (var models = new SpringAiProviderModels(selected -> key, List.of(route), fixture.endpoints())) {
                    assertThat(models.call(route, request(false)).promptTokens()).isEqualTo(7);
                    assertThat(fixture.credential.get()).isIn(key, "Bearer " + key);
                    assertThat(fixture.request.get()).doesNotContain(key);
                }
            }
            assertThat(fixture.calls).hasValue(2);
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void actualAdapterMakesOneBoundedNonStreamingRequest(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, success(provider, false, "stop"))) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                var response = models.call(route, request(false));
                assertThat(response.text()).isEqualTo("{\"kind\":\"UNSUPPORTED\",\"toolName\":\"none\",\"arguments\":{}}");
                assertThat(response.promptTokens()).isEqualTo(7);
                assertThat(response.completionTokens()).isEqualTo(3);
                assertThat(fixture.calls).hasValue(1);
                var body = JSON.readTree(fixture.request.get());
                assertThat(body.toString()).contains("question").doesNotContain(FAKE_KEY);
            }
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void providerClientsDoNotConsultTheJvmDefaultProxySelector(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, success(provider, false, "stop"))) {
            var selected = new AtomicInteger();
            ProxySelector previous = ProxySelector.getDefault();
            ProxySelector.setDefault(new ProxySelector() {
                @Override public List<Proxy> select(URI uri) {
                    selected.incrementAndGet();
                    return List.of(Proxy.NO_PROXY);
                }
                @Override public void connectFailed(URI uri, SocketAddress address, IOException error) { }
            });
            try {
                var route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
                try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                    assertThat(models.call(route, request(false)).promptTokens()).isEqualTo(7);
                }
                assertThat(fixture.calls).hasValue(1);
                assertThat(selected).hasValue(0);
            } finally {
                ProxySelector.setDefault(previous);
            }
        }
    }

    @ParameterizedTest
    @CsvSource(value = {
            "GEMINI,ABSENT,NULL,NULL", "GEMINI,EMPTY,NULL,NULL", "GEMINI,NULL_OBJECT,NULL,NULL",
            "GEMINI,INPUT,7,NULL", "GEMINI,OUTPUT,NULL,3", "GEMINI,ZERO,0,0",
            "DEEPSEEK,ABSENT,NULL,NULL", "DEEPSEEK,EMPTY,NULL,NULL", "DEEPSEEK,NULL_OBJECT,NULL,NULL",
            "DEEPSEEK,INPUT,7,NULL", "DEEPSEEK,OUTPUT,NULL,3", "DEEPSEEK,ZERO,0,0"
    }, nullValues = "NULL")
    void nativeUsagePresenceIsNeverFabricated(Provider provider, String shape, Integer expectedInput, Integer expectedOutput) throws Exception {
        ObjectNode envelope = (ObjectNode) JSON.readTree(success(provider, false, "stop"));
        String field = provider == Provider.GEMINI ? "usageMetadata" : "usage";
        String input = provider == Provider.GEMINI ? "promptTokenCount" : "prompt_tokens";
        String output = provider == Provider.GEMINI ? "candidatesTokenCount" : "completion_tokens";
        switch (shape) {
            case "ABSENT" -> envelope.remove(field);
            case "NULL_OBJECT" -> envelope.putNull(field);
            default -> {
                ObjectNode usage = JSON.createObjectNode();
                if (expectedInput != null) usage.put(input, expectedInput);
                if (expectedOutput != null) usage.put(output, expectedOutput);
                envelope.set(field, usage);
            }
        }
        var meters = new SimpleMeterRegistry();
        try (Fixture fixture = new Fixture(200, JSON.writeValueAsString(envelope))) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                if (provider == Provider.GEMINI && "NULL_OBJECT".equals(shape)) {
                    // The pinned GenAI SDK rejects an explicit null object during envelope deserialization.
                    assertThatThrownBy(() -> models.call(route, request(false)))
                            .isInstanceOfSatisfying(GatewayAttemptFailure.class,
                                    failure -> assertThat(failure.kind()).isEqualTo(FailureKind.STRUCTURED_OUTPUT));
                    assertThat(fixture.calls).hasValue(1);
                    assertThat(meters.getMeters()).isEmpty();
                    return;
                }
                var result = models.call(route, request(false));
                assertThat(result.text()).contains("UNSUPPORTED");
                assertThat(result.promptTokens()).isEqualTo(expectedInput);
                assertThat(result.completionTokens()).isEqualTo(expectedOutput);
                Instant now = Instant.parse("2026-10-14T00:00:00Z");
                var prices = new AiPriceCatalogProperties(List.of(new AiPriceCatalogProperties.Price(provider,
                        "fixture-model", "fixture-price-only", URI.create("https://prices.example.test/fixture"),
                        now.minusSeconds(60), now.minusSeconds(60), now.plusSeconds(60), BigDecimal.ONE, BigDecimal.TEN)));
                new AiGatewayTelemetry(meters, prices, Clock.fixed(now, ZoneOffset.UTC))
                        .record(Capability.INTENT, route, 1, "SUCCESS", result);
                if (expectedInput == null || expectedOutput == null) {
                    assertThat(meters.get("smartcattle.ai.provider.cost.estimates").tag("status", "UNKNOWN")
                            .tag("reason", "USAGE_UNKNOWN").counter().count()).isEqualTo(1);
                    assertThat(meters.find("smartcattle.ai.provider.cost.usd").counter()).isNull();
                } else {
                    assertThat(meters.get("smartcattle.ai.provider.cost.estimates").tag("status", "KNOWN").counter().count()).isEqualTo(1);
                    assertThat(meters.get("smartcattle.ai.provider.cost.usd").counter().count()).isZero();
                }
                assertThat(fixture.calls).hasValue(1);
            }
        } finally { meters.close(); }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void nativeToolCallRemainsOnlyADraft(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, success(provider, true, "stop"))) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                var response = models.call(route, request(true));
                assertThat(response.functions()).containsExactly(new FunctionDraft("no_action", "{\"reason\":\"UNSUPPORTED\"}"));
                assertThat(fixture.calls).hasValue(1); // No SDK tool-execution loop or callback dispatch.
            }
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void authenticationErrorsAreSanitizedAndNotRetried(Provider provider) throws Exception {
        status(provider, 401, FailureKind.AUTHENTICATION);
        status(provider, 403, FailureKind.AUTHENTICATION);
    }
    @ParameterizedTest @EnumSource(Provider.class)
    void transientStatusesAreClassifiedWithoutHiddenRetries(Provider provider) throws Exception {
        status(provider, 429, FailureKind.RATE_LIMIT);
        status(provider, 500, FailureKind.SERVER);
    }
    @ParameterizedTest @EnumSource(Provider.class)
    void truncatedGenerationIsNotAnAcceptedResult(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, success(provider, false, "length"))) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                assertThatThrownBy(() -> models.call(route, request(false)))
                        .isInstanceOfSatisfying(GatewayAttemptFailure.class, error -> assertThat(error.kind()).isEqualTo(FailureKind.STRUCTURED_OUTPUT));
            }
        }
    }
    @ParameterizedTest @EnumSource(Provider.class)
    void malformedProviderEnvelopeIsStructuredFailureNotAnInternalError(Provider provider) throws Exception {
        try (Fixture fixture = new Fixture(200, "{}")) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                assertThatThrownBy(() -> models.call(route, request(false)))
                        .isInstanceOfSatisfying(GatewayAttemptFailure.class, error -> {
                            assertThat(error.kind()).isEqualTo(FailureKind.STRUCTURED_OUTPUT);
                            assertThat(error.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                        });
                assertThat(fixture.calls).hasValue(1);
            }
        }
    }
    @ParameterizedTest @EnumSource(value = Provider.class, names = {"OPENAI", "ANTHROPIC"})
    void oversizedAuthErrorCannotTurnIntoNetworkFallback(Provider provider) throws Exception {
        for (int code : List.of(401, 403)) {
            try (Fixture fixture = new Fixture(code, "x".repeat(70000))) {
                Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
                try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                    assertThatThrownBy(() -> models.call(route, request(false)))
                            .isInstanceOfSatisfying(GatewayAttemptFailure.class,
                                    error -> assertThat(error.kind()).isEqualTo(FailureKind.AUTHENTICATION));
                    assertThat(fixture.calls).hasValue(1);
                }
            }
        }
    }
    @ParameterizedTest @EnumSource(value = Provider.class, names = {"OPENAI", "DEEPSEEK"})
    void emptyProviderResponseDoesNotLeakPromptOrKeyThroughSdkLogging(Provider provider) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(provider == Provider.OPENAI
                ? "org.springframework.ai.openai.OpenAiChatModel" : "org.springframework.ai.deepseek.DeepSeekChatModel");
        var captured = new ListAppender<ILoggingEvent>(); captured.start(); logger.addAppender(captured);
        String privateInput = "private-farm-data-that-must-never-be-logged";
        String body = provider == Provider.DEEPSEEK ? "{}"
                : "{\"id\":\"fixture\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"fixture-model\",\"choices\":[]}";
        try (Fixture fixture = new Fixture(200, body)) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                assertThatThrownBy(() -> models.call(route, new GenerationRequest(Capability.INTENT,
                        privateInput, privateInput, null, List.of()))).isInstanceOf(GatewayAttemptFailure.class);
                assertThat(captured.list).isNotEmpty().allSatisfy(event -> assertThat(event.getFormattedMessage())
                        .doesNotContain(privateInput, FAKE_KEY));
            }
        } finally { logger.detachAppender(captured); captured.stop(); }
    }
    @ParameterizedTest @EnumSource(Provider.class)
    void defaultOptionsArePreservedWithAndWithoutToolDeclarations(Provider provider) throws Exception {
        for (boolean draft : List.of(false, true)) {
            try (Fixture fixture = new Fixture(200, success(provider, draft, "stop"))) {
                Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
                try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                    models.call(route, request(draft));
                    var body = JSON.readTree(fixture.request.get());
                    switch (provider) {
                        case OPENAI -> {
                            assertThat(body.path("model").asString()).isEqualTo("fixture-model");
                            assertThat(body.path("temperature").asDouble()).isEqualTo(0.1);
                            assertThat(body.path("store").asBoolean()).isFalse();
                            assertThat(body.path("parallel_tool_calls").asBoolean()).isFalse();
                            assertThat(body.has("max_tokens") ? body.path("max_tokens").asInt()
                                    : body.path("max_completion_tokens").asInt()).isEqualTo(2048);
                            if (draft) assertThat(body.path("tool_choice").asString()).isEqualTo("required");
                            else assertThat(body.at("/response_format/type").asString()).isEqualTo("json_object");
                        }
                        case ANTHROPIC -> {
                            assertThat(body.path("model").asString()).isEqualTo("fixture-model");
                            assertThat(body.path("max_tokens").asInt()).isEqualTo(2048);
                            assertThat(body.path("temperature").asDouble()).isEqualTo(0.1);
                            if (draft) assertThat(body.at("/tool_choice/disable_parallel_tool_use").asBoolean()).isTrue();
                        }
                        case GEMINI -> {
                            assertThat(fixture.path.get()).contains("fixture-model");
                            assertThat(body.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(2048);
                            assertThat(body.at("/generationConfig/temperature").asDouble()).isEqualTo(0.1);
                            assertThat(body.at("/generationConfig/candidateCount").asInt()).isEqualTo(1);
                            assertThat(body.at("/generationConfig/thinkingConfig/includeThoughts").asBoolean()).isFalse();
                            if (!draft) assertThat(body.at("/generationConfig/responseMimeType").asString()).isEqualTo("application/json");
                        }
                        case DEEPSEEK -> {
                            assertThat(body.path("model").asString()).isEqualTo("fixture-model");
                            assertThat(body.path("max_tokens").asInt()).isEqualTo(2048);
                            assertThat(body.path("temperature").asDouble()).isEqualTo(0.1);
                        }
                    }
                }
            }
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void crossHostRedirectsAreRejectedWithoutFollowingOrRelabelingEvidence(Provider provider) throws Exception {
        for (int redirectCode : List.of(301, 302, 307, 308)) {
            AtomicInteger targetCalls = new AtomicInteger();
            HttpServer redirectTarget = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            redirectTarget.createContext("/", exchange -> {
                targetCalls.incrementAndGet();
                exchange.sendResponseHeaders(200, 0);
                exchange.close();
            });
            redirectTarget.start();
            try (AutoCloseable targetServer = () -> redirectTarget.stop(0);
                 Fixture fixture = new Fixture(redirectCode, "redirect",
                         Map.of("Location", "http://127.0.0.1:" + redirectTarget.getAddress().getPort() + "/steal"))) {
                Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
                try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                    assertThatThrownBy(() -> models.call(route, request(false)))
                            .isInstanceOfSatisfying(GatewayAttemptFailure.class, error -> {
                                assertThat(error.kind()).isEqualTo(FailureKind.NETWORK);
                                assertThat(error.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                                assertThat(error.retryAfterSeconds()).isNull();
                            });
                    assertThat(fixture.calls).hasValue(1);
                    assertThat(targetCalls).hasValue(0);
                }
            }
        }
    }

    @ParameterizedTest @EnumSource(Provider.class)
    void rateLimitRetryAfterHeaderIsParsedClampedOrOmitted(Provider provider) throws Exception {
        Clock fixed = Clock.fixed(Instant.parse("2026-10-14T00:00:00Z"), ZoneOffset.UTC);
        String futureDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(fixed.instant().plusSeconds(17).atZone(ZoneOffset.UTC));
        String pastDate = DateTimeFormatter.RFC_1123_DATE_TIME.format(fixed.instant().minusSeconds(10).atZone(ZoneOffset.UTC));
        record Case(Map<String, String> headers, Integer expected) { }
        for (Case c : List.of(
                new Case(Map.of("Retry-After", "42"), 42),
                new Case(Map.of("Retry-After", "9999"), 300),
                new Case(Map.of("Retry-After", futureDate), 17),
                new Case(Map.of("Retry-After", "0"), null),
                new Case(Map.of("Retry-After", "-5"), null),
                new Case(Map.of("Retry-After", pastDate), null),
                new Case(Map.of("Retry-After", "not-a-delay"), null),
                new Case(Map.of(), null))) {
            try (Fixture fixture = new Fixture(429, "{\"error\":\"" + FAKE_KEY + "\"}", c.headers())) {
                Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
                try (var models = new SpringAiProviderModels(p -> FAKE_KEY, List.of(route), fixture.endpoints(), fixed)) {
                    assertThatThrownBy(() -> models.call(route, request(false)))
                            .isInstanceOfSatisfying(GatewayAttemptFailure.class, error -> {
                                assertThat(error.kind()).isEqualTo(FailureKind.RATE_LIMIT);
                                assertThat(error.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                                assertThat(error.retryAfterSeconds()).isEqualTo(c.expected());
                                assertThat(error.getMessage()).doesNotContain(FAKE_KEY);
                            });
                }
            }
        }
    }

    private void status(Provider provider, int status, FailureKind expected) throws Exception {
        String body = "{\"error\":{\"code\":" + status + ",\"type\":\"fixture_error\",\"message\":\"" + FAKE_KEY + " private farm data\"}}";
        try (Fixture fixture = new Fixture(status, body)) {
            Route route = new Route(provider, "fixture-model", Duration.ofSeconds(2), 1);
            try (var models = new SpringAiProviderModels(credentials(), List.of(route), fixture.endpoints())) {
                assertThatThrownBy(() -> models.call(route, request(false))).isInstanceOfSatisfying(GatewayAttemptFailure.class, error -> {
                    assertThat(error.kind()).isEqualTo(expected);
                    assertThat(error.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                    assertThat(error.getMessage()).doesNotContain(FAKE_KEY, "private farm data");
                    assertThat(error.getCause()).isNull();
                });
                assertThat(fixture.calls).hasValue(1);
            }
        }
    }
    private static String success(Provider provider, boolean draft, String finish) {
        String text = "{\"kind\":\"UNSUPPORTED\",\"toolName\":\"none\",\"arguments\":{}}";
        Object result = switch (provider) {
            case OPENAI, DEEPSEEK -> Map.of("id", "fixture", "object", "chat.completion", "created", 1, "model", "fixture-model",
                    "choices", List.of(Map.of("index", 0, "finish_reason", "length".equals(finish) ? "length" : draft ? "tool_calls" : "stop", "message",
                            draft ? Map.of("role", "assistant", "content", "", "tool_calls", List.of(Map.of("id", "call1", "type", "function", "function",
                                    Map.of("name", "no_action", "arguments", "{\"reason\":\"UNSUPPORTED\"}")))) : Map.of("role", "assistant", "content", text))),
                    "usage", Map.of("prompt_tokens", 7, "completion_tokens", 3, "total_tokens", 10));
            case ANTHROPIC -> Map.of("id", "fixture", "type", "message", "role", "assistant", "model", "fixture-model",
                    "stop_reason", "length".equals(finish) ? "max_tokens" : draft ? "tool_use" : "end_turn",
                    "content", List.of(draft ? Map.of("type", "tool_use", "id", "call1", "name", "no_action", "input", Map.of("reason", "UNSUPPORTED"))
                            : Map.of("type", "text", "text", text)), "usage", Map.of("input_tokens", 7, "output_tokens", 3));
            case GEMINI -> Map.of("modelVersion", "fixture-model", "responseId", "fixture", "candidates", List.of(Map.of("index", 0, "finishReason", "length".equals(finish) ? "MAX_TOKENS" : "STOP",
                    "content", Map.of("role", "model", "parts", List.of(draft ? Map.of("functionCall", Map.of("name", "no_action", "args", Map.of("reason", "UNSUPPORTED"))) : Map.of("text", text))))),
                    "usageMetadata", Map.of("promptTokenCount", 7, "candidatesTokenCount", 3, "totalTokenCount", 10));
        };
        return JSON.writeValueAsString(result);
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicInteger calls = new AtomicInteger();
        final AtomicReference<String> path = new AtomicReference<>();
        final AtomicReference<String> request = new AtomicReference<>();
        final AtomicReference<String> credential = new AtomicReference<>();
        Fixture(int status, String body) throws Exception { this(status, body, Map.of()); }
        Fixture(int status, String body, Map<String, String> headers) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                path.set(exchange.getRequestURI().toString());
                request.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                String key = exchange.getRequestHeaders().getFirst("Authorization");
                if (key == null) key = exchange.getRequestHeaders().getFirst("x-api-key");
                if (key == null) key = exchange.getRequestHeaders().getFirst("x-goog-api-key");
                credential.set(key);
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                headers.forEach((name, value) -> exchange.getResponseHeaders().set(name, value));
                exchange.sendResponseHeaders(status, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
                exchange.close();
            });
            server.start();
        }
        Map<Provider, String> endpoints() {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            return Map.of(Provider.OPENAI, url + "/v1", Provider.ANTHROPIC, url, Provider.GEMINI, url, Provider.DEEPSEEK, url);
        }
        @Override public void close() { server.stop(0); }
    }
}
