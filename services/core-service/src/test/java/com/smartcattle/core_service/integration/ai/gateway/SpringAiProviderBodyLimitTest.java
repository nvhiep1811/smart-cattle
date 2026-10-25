package com.smartcattle.core_service.integration.ai.gateway;

import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real SDK adapters against loopback only; padding grows the envelope, not the normalized text. */
class SpringAiProviderBodyLimitTest {
    private static final int LIMIT = 65536;
    private static final String PRIVATE_BODY = "fixture-private-provider-error";

    @ParameterizedTest
    @EnumSource(value = Provider.class, names = {"GEMINI", "DEEPSEEK"})
    void acceptsExactEnvelopeByteLimitForFixedLengthAndChunkedResponses(Provider provider) throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            try (Fixture fixture = new Fixture(200, paddedSuccess(provider, LIMIT), chunked)) {
                Route route = route(provider);
                try (var models = models(route, fixture)) {
                    var output = models.call(route, request());
                    assertThat(output.text()).isEqualTo("{}");
                    assertThat(output.promptTokens()).isEqualTo(7);
                    assertThat(output.completionTokens()).isEqualTo(3);
                    assertThat(fixture.calls).hasValue(1);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Provider.class, names = {"GEMINI", "DEEPSEEK"})
    void rejectsOversizedEnvelopeBeforeSdkDeserializationWithoutRetry(Provider provider) throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            try (Fixture fixture = new Fixture(200, paddedSuccess(provider, LIMIT + 1), chunked)) {
                Route route = route(provider);
                try (var models = models(route, fixture)) {
                    assertThatThrownBy(() -> models.call(route, request()))
                            .isInstanceOfSatisfying(GatewayAttemptFailure.class, failure -> {
                                assertThat(failure.kind()).isEqualTo(FailureKind.STRUCTURED_OUTPUT);
                                assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                                assertThat(failure.getCause()).isNull();
                            });
                    assertThat(fixture.calls).hasValue(1);
                }
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = Provider.class, names = {"GEMINI", "DEEPSEEK"})
    void oversizedUnparseableErrorBodiesPreserveStatusEvidenceAndNeverRetry(Provider provider) throws Exception {
        for (boolean chunked : new boolean[]{false, true}) {
            for (int status : new int[]{401, 403, 429, 500}) {
                // Deliberately not a provider JSON error envelope: classification must use HTTP status.
                byte[] body = (PRIVATE_BODY + "x".repeat(LIMIT)).getBytes(StandardCharsets.UTF_8);
                try (Fixture fixture = new Fixture(status, body, chunked)) {
                    Route route = route(provider);
                    try (var models = models(route, fixture)) {
                        FailureKind expected = status == 401 || status == 403 ? FailureKind.AUTHENTICATION
                                : status == 429 ? FailureKind.RATE_LIMIT : FailureKind.SERVER;
                        assertThatThrownBy(() -> models.call(route, request()))
                                .isInstanceOfSatisfying(GatewayAttemptFailure.class, failure -> {
                                    assertThat(failure.kind()).isEqualTo(expected);
                                    assertThat(failure.evidence()).isEqualTo(AiFailureEvidence.COMPLETE_NO_RESULT);
                                    assertThat(failure.getMessage()).doesNotContain(PRIVATE_BODY);
                                    assertThat(failure.getCause()).isNull();
                                });
                        assertThat(fixture.calls).hasValue(1);
                    }
                }
            }
        }
    }

    private static Route route(Provider provider) {
        return new Route(provider, "fixture-model", Duration.ofSeconds(3), 1);
    }

    private static SpringAiProviderModels models(Route route, Fixture fixture) {
        return new SpringAiProviderModels(provider -> "fixture-only-not-a-live-key", List.of(route),
                Map.of(route.provider(), "http://127.0.0.1:" + fixture.server.getAddress().getPort()));
    }

    private static GenerationRequest request() {
        return new GenerationRequest(Capability.INTENT, "Return JSON only", "fixture question", null, List.of());
    }

    private static byte[] paddedSuccess(Provider provider, int bytes) {
        String envelope = provider == Provider.GEMINI
                ? "{\"modelVersion\":\"fixture-model\",\"responseId\":\"fixture\",\"candidates\":[{\"index\":0,"
                    + "\"finishReason\":\"STOP\",\"content\":{\"role\":\"model\",\"parts\":[{\"text\":\"{}\"}]}}],"
                    + "\"usageMetadata\":{\"promptTokenCount\":7,\"candidatesTokenCount\":3,\"totalTokenCount\":10}}"
                : "{\"id\":\"fixture\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"fixture-model\","
                    + "\"choices\":[{\"index\":0,\"finish_reason\":\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"{}\"}}],"
                    + "\"usage\":{\"prompt_tokens\":7,\"completion_tokens\":3,\"total_tokens\":10}}";
        // Leading JSON whitespace is valid and is still part of the pre-deserialization byte budget.
        return (" ".repeat(bytes - envelope.getBytes(StandardCharsets.UTF_8).length) + envelope)
                .getBytes(StandardCharsets.UTF_8);
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger calls = new AtomicInteger();

        Fixture(int status, byte[] body, boolean chunked) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                try (exchange) {
                    calls.incrementAndGet();
                    exchange.getRequestBody().readAllBytes();
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, chunked ? 0 : body.length);
                    try (var output = exchange.getResponseBody()) { output.write(body); }
                }
            });
            server.start();
        }

        @Override public void close() { server.stop(0); }
    }
}
