package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.integration.ai.gateway.AiAttemptObserver;
import com.smartcattle.core_service.integration.ai.gateway.LoopbackGeminiModels;
import com.smartcattle.core_service.integration.ai.gateway.RoutingAiGateway;
import com.smartcattle.core_service.integration.ai.gateway.SpringAiProviderModels;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;

/** Current production planners/router/SDK against synthetic loopback HTTP, not live-provider acceptance. */
public final class AgentAdviceLoopbackFixture implements AutoCloseable {
    public final AtomicInteger plannerCalls = new AtomicInteger(), generatorCalls = new AtomicInteger();
    public volatile boolean rejectGeneration;
    private final HttpServer server;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final SpringAiProviderModels models;
    private final RoutingAiGateway gateway;
    private final ObjectMapper json = new ObjectMapper();

    public AgentAdviceLoopbackFixture() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(workers);
        server.createContext("/", exchange -> {
            try (exchange) {
                String payload = new String(exchange.getRequestBody().readNBytes(65537), StandardCharsets.UTF_8);
                // Only the production advice projection carries this field, including its allowed empty value.
                boolean advice = payload.contains("allowedGuidance");
                if (advice) generatorCalls.incrementAndGet();
                else plannerCalls.incrementAndGet();
                boolean rejected = advice && rejectGeneration;
                byte[] response = rejected ? "{}".getBytes(StandardCharsets.UTF_8) : envelope(advice
                        ? "{\"paragraphs\":[\"Record observations before deciding.\"],\"factIds\":[],\"guidanceCodes\":[]}"
                        : "{\"kind\":\"ADVICE\",\"toolName\":\"none\",\"arguments\":{}}");
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(rejected ? 429 : 200, response.length);
                try (var output = exchange.getResponseBody()) { output.write(response); }
            }
        });
        server.start();
        SpringAiProviderModels created = null;
        try {
            var route = new Route(Provider.GEMINI, "fixture-model", Duration.ofSeconds(3), 1);
            created = LoopbackGeminiModels.create(route, server.getAddress().getPort());
            gateway = new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route), Capability.ADVICE, List.of(route)),
                    Duration.ofSeconds(4), false, created, AiAttemptObserver.noop());
            models = created;
        } catch (RuntimeException failure) {
            if (created != null) created.close();
            server.stop(0);
            workers.shutdownNow();
            throw failure;
        }
    }
    private byte[] envelope(String text) throws IOException {
        return json.writeValueAsBytes(Map.of("modelVersion", "fixture-model", "responseId", "fixture",
                "candidates", List.of(Map.of("index", 0, "finishReason", "STOP",
                        "content", Map.of("role", "model", "parts", List.of(Map.of("text", text))))),
                "usageMetadata", Map.of("promptTokenCount", 7, "candidatesTokenCount", 3, "totalTokenCount", 10)));
    }
    public AgentIntentPlanner planner() {
        return new GatewayIntentPlanner(gateway, new GeminiIntentDecoder(json));
    }
    public AgentAdviceGenerator generator() {
        return new GatewayAdviceGenerator(gateway, new AgentAdviceGrounding(), new GeminiAdviceDecoder());
    }
    @Override public void close() {
        try { gateway.close(); models.close(); }
        finally {
            server.stop(0);
            workers.shutdownNow();
            try {
                if (!workers.awaitTermination(3, TimeUnit.SECONDS)) throw new IllegalStateException("Loopback workers did not stop");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
