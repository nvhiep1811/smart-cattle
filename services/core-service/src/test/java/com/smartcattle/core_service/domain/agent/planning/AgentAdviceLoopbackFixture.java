package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.planning.AgentAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.AgentIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Synthetic local provider responses; no credentials or external network. */
public final class AgentAdviceLoopbackFixture implements AutoCloseable {
    public final AtomicInteger plannerCalls = new AtomicInteger(), generatorCalls = new AtomicInteger();
    public volatile boolean rejectGeneration;
    private final HttpServer server;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final ObjectMapper json = new ObjectMapper();

    public AgentAdviceLoopbackFixture() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/plan", exchange -> {
            plannerCalls.incrementAndGet(); exchange.getRequestBody().readAllBytes();
            byte[] response = envelope("{\"kind\":\"ADVICE\",\"toolName\":\"none\",\"arguments\":{}}");
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) { output.write(response); }
            exchange.close();
        });
        server.createContext("/generate", exchange -> {
            generatorCalls.incrementAndGet(); exchange.getRequestBody().readAllBytes();
            byte[] response = rejectGeneration ? "{}".getBytes(StandardCharsets.UTF_8)
                    : envelope("{\"paragraphs\":[\"Record observations before deciding.\"],\"factIds\":[],\"guidanceCodes\":[]}");
            exchange.sendResponseHeaders(rejectGeneration ? 429 : 200, response.length);
            try (var output = exchange.getResponseBody()) { output.write(response); }
            exchange.close();
        });
        server.start();
    }
    private byte[] envelope(String text) throws IOException {
        return json.writeValueAsBytes(Map.of("candidates", List.of(Map.of("finishReason", "STOP",
                "content", Map.of("parts", List.of(Map.of("text", text)))))));
    }
    public AgentIntentPlanner planner() {
        return new GeminiIntentPlanner(json, new GeminiIntentDecoder(json), "fake-key", "test-model", http, uri("/plan"));
    }
    public AgentAdviceGenerator generator() {
        return new GeminiAdviceGenerator(new AgentAdviceGrounding(), new GeminiAdviceDecoder(), "fake-key", "test-model", http, uri("/generate"));
    }
    private URI uri(String path) { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path); }
    @Override public void close() { server.stop(0); http.close(); }
}
