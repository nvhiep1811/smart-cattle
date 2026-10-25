package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class GeminiIntentPlannerTest {
    @Test
    void sendsCurrentGenerateContentJsonFormatEnum() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AtomicReference<JsonNode> captured = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/intent", exchange -> {
            try {
                captured.set(json.readTree(exchange.getRequestBody()));
                byte[] response = "{\"candidates\":[{\"finishReason\":\"STOP\",\"content\":{\"parts\":[{\"text\":\"{\\\"toolName\\\":\\\"none\\\"}\"}]}}]}"
                        .getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            } finally {
                exchange.close();
            }
        });
        server.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/intent");
            GeminiIntentPlanner planner = new GeminiIntentPlanner(json, new GeminiIntentDecoder(json),
                    "test-key", "test-model", http, endpoint);
            assertThat(planner.plan("Delete all cattle").toolName()).isEqualTo("none");
            JsonNode format = captured.get().path("generationConfig").path("responseFormat").path("text");
            assertThat(format.path("mimeType").asText()).isEqualTo("APPLICATION_JSON");
            assertThat(format.path("schema").path("required").toString()).contains("kind");
            String declaredTools = format.path("schema").path("properties").path("toolName")
                    .path("enum").toString();
            assertThat(declaredTools).contains("herd.report", "health.report", "feeding.report");
            assertThat(declaredTools).contains("barn.list", "barn.get", "production_batch.list", "production_batch.get");
            assertThat(captured.get().path("systemInstruction").toString())
                    .contains("health.report", "feeding.report", "herd.report");
            assertThat(captured.get().path("generationConfig").path("thinkingConfig")
                    .path("thinkingLevel").asText()).isEqualTo("LOW");
            assertThat(captured.get().path("generationConfig").path("maxOutputTokens").asInt()).isEqualTo(2048);
            planner.plan("What about that one?", List.of("Find cattle SC-01"));
            String submitted = captured.get().at("/contents/0/parts/0/text").asText();
            assertThat(submitted).contains("Find cattle SC-01", "Current request:\nWhat about that one?");
            assertThat(submitted).doesNotContain("tool_result", "test-key");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void missingApiKeyFailsClosedWithoutCallingProvider() {
        ObjectMapper json = new ObjectMapper();
        GeminiIntentPlanner planner = new GeminiIntentPlanner(json, new GeminiIntentDecoder(json), "", "gemini-3.6-flash");
        assertThatThrownBy(() -> planner.plan("Find cattle SC-01"))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void repeatedProviderFailuresOpenReadOnlyCircuit() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/intent", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            ObjectMapper json = new ObjectMapper();
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/intent");
            GeminiIntentPlanner planner = new GeminiIntentPlanner(json, new GeminiIntentDecoder(json),
                    "test-key", "test-model", HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3)).build(), endpoint);
            for (int attempt = 0; attempt < 6; attempt++) {
                assertThatThrownBy(() -> planner.plan("Find cattle SC-01"))
                        .isInstanceOfSatisfying(AppException.class,
                                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
            }
            assertThat(requests.get()).isEqualTo(5);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsDeclaredOversizeWithoutWaitingForProviderBody() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/intent", exchange -> {
            exchange.sendResponseHeaders(200, 1_000_000);
            try {
                exchange.getResponseBody().write(1);
                exchange.getResponseBody().flush();
                Thread.sleep(5_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        try {
            ObjectMapper json = new ObjectMapper();
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/intent");
            GeminiIntentPlanner planner = new GeminiIntentPlanner(json, new GeminiIntentDecoder(json),
                    "test-key", "test-model", HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3)).build(), endpoint);
            assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                    assertThatThrownBy(() -> planner.plan("Find cattle SC-01"))
                            .isInstanceOfSatisfying(AppException.class,
                                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)));
        } finally {
            server.stop(0);
        }
    }
}
