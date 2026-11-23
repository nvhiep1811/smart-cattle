package com.smartcattle.core_service.integration.ai.gateway;

import com.sun.net.httpserver.HttpServer;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.json.JsonMapper;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Only test source may replace fixed production endpoints. No Agent/auth/quota/domain port is mocked. */
@TestConfiguration(proxyBeanMethods = false)
public class ByokLoopbackProviderFixture {
    public enum Phase { INTENT, READ_ANSWER, ADVICE, ACTION_DRAFT }

    public static final class Server implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
        public final List<String> keys = new CopyOnWriteArrayList<>();
        public final List<String> bodies = new CopyOnWriteArrayList<>();
        public final List<Phase> phases = new CopyOnWriteArrayList<>();
        public volatile int farmStatus = 200;
        public volatile boolean adviceIntent;
        public volatile Runnable afterFarmFailure = () -> { };
        public volatile Runnable afterIntent = () -> { };
        private final JsonMapper json = JsonMapper.builder().build();
        public Server() throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setExecutor(workers);
            server.createContext("/", exchange -> {
                try (exchange) {
                    String key = exchange.getRequestHeaders().getFirst("Authorization");
                    String request = new String(exchange.getRequestBody().readNBytes(65537), StandardCharsets.UTF_8);
                    keys.add(key); bodies.add(request);
                    boolean platform = "Bearer platform-fixture-key".equals(key);
                    int status = platform ? 200 : farmStatus;
                    if (status != 200) afterFarmFailure.run();
                    var payload = json.readTree(request);
                    // Native SDK encodes JSON schema as a string; match the read-answer instruction separately.
                    Phase phase = payload.has("tools") ? Phase.ACTION_DRAFT
                            : request.contains("ONE result the farm's server already read") ? Phase.READ_ANSWER
                            : request.contains("allowedGuidance") ? Phase.ADVICE : Phase.INTENT;
                    phases.add(phase);
                    Object message = phase == Phase.ACTION_DRAFT
                            ? Map.of("role", "assistant", "tool_calls", List.of(Map.of("id", "fixture-call", "type", "function", "function",
                                    Map.of("name", "no_action", "arguments", "{\"reason\":\"MISSING_DETAILS\",\"missingField\":\"MULTIPLE\"}"))))
                            : Map.of("role", "assistant", "content", phase == Phase.READ_ANSWER
                                    ? "{\"paragraphs\":[\"Đây là thông tin chuồng nuôi đã ghi nhận.\"]}"
                                    : phase == Phase.ADVICE
                                    ? "{\"paragraphs\":[\"Theo dõi tình trạng đàn và liên hệ cán bộ chuyên môn khi có bất thường.\"],\"factIds\":[],\"guidanceCodes\":[]}"
                                    : adviceIntent ? "{\"kind\":\"ADVICE\",\"toolName\":\"none\",\"arguments\":{}}"
                                    : "{\"kind\":\"READ\",\"toolName\":\"barn.list\",\"arguments\":{}}");
                    if (status == 200 && adviceIntent && phase == Phase.INTENT) afterIntent.run();
                    String body = status == 200 ? json.writeValueAsString(Map.of("id", "fixture", "object", "chat.completion", "created", 1,
                            "model", "fixture-model", "choices", List.of(Map.of("index", 0, "finish_reason", phase == Phase.ACTION_DRAFT ? "tool_calls" : "stop", "message", message)),
                            "usage", Map.of("prompt_tokens", 7, "completion_tokens", 3, "total_tokens", 10)))
                            : "{\"error\":{\"message\":\"fixture failure\",\"type\":\"fixture_error\",\"code\":\"fixture\"}}";
                    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().set("Content-Type", "application/json");
                    exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes);
                }
            });
            server.start();
        }
        public void reset() { keys.clear(); bodies.clear(); phases.clear(); farmStatus = 200; adviceIntent = false; afterFarmFailure = () -> { }; afterIntent = () -> { }; }
        Map<Provider, String> endpoints() { return Map.of(Provider.OPENAI, "http://127.0.0.1:" + server.getAddress().getPort() + "/v1"); }
        @Override public void close() { server.stop(0); workers.shutdownNow(); }
    }
    @Bean(destroyMethod = "close") Server byokProviderServer() throws Exception { return new Server(); }
    @Bean(destroyMethod = "close") @Primary
    AiProviderModelRegistry loopbackByokRegistry(AiCredentialResolver resolver, Server server) {
        return new AiProviderModelRegistry((context, attempt) -> {
            try (var secret = resolver.requireSecret(context, attempt.credential())) {
                String value = secret.value();
                var models = new SpringAiProviderModels(provider -> value, List.of(attempt.route()), server.endpoints());
                return new AiProviderModelRegistry.Model() {
                    @Override public GenerationOutput call(Route route, GenerationRequest request) { return models.call(route, request); }
                    @Override public void close() { models.close(); }
                };
            }
        }, resolver::requireAllowed, Clock.systemUTC(), 128);
    }
}
