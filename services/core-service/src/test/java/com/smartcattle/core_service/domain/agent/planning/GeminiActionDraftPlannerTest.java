package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class GeminiActionDraftPlannerTest {
    @Test
    void missingApiKeyFailsClosedBeforeNetworkCall() {
        GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(
                new ObjectMapper(), new GeminiActionDraftDecoder(), "", "gemini-3.6-flash");
        assertThatThrownBy(() -> planner.plan("Lên lịch vệ sinh cho BO-01 ngày 03/10/2026 lúc 08:30"))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    @Test
    void invalidMessageDoesNotReachProvider() {
        GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(
                new ObjectMapper(), new GeminiActionDraftDecoder(), "test-key", "gemini-3.6-flash");
        assertThatThrownBy(() -> planner.plan(" "))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
        assertThatThrownBy(() -> planner.plan("x".repeat(2001)))
                .isInstanceOfSatisfying(AppException.class,
                        error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.INVALID_INPUT));
    }

    @Test
    void sendsOnlyBoundedUserTextAndFiveDeclaredFunctions() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/draft", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {"candidates":[{"finishReason":"STOP","content":{"parts":[{"functionCall":{"name":"no_action","args":{"reason":"UNSUPPORTED"}}}]}}]}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var output = exchange.getResponseBody()) {
                output.write(response);
            }
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/draft");
            GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(new ObjectMapper(),
                    new GeminiActionDraftDecoder(), "test-key", "test-model",
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(), endpoint);
            assertThat(planner.plan("Vệ sinh cho BO-01 03/10/2026 lúc 08:30"))
                    .isEqualTo(new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null));
            var request = new ObjectMapper().readTree(requestBody.get());
            assertThat(request.path("tools").path(0).path("functionDeclarations").size()).isEqualTo(11);
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(0).path("name").asText())
                    .isEqualTo("propose_care_schedule");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(1).path("name").asText())
                    .isEqualTo("propose_work_task");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(2).path("name").asText())
                    .isEqualTo("propose_feeding_schedule");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(3).path("name").asText())
                    .isEqualTo("propose_vaccination_schedule");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(4).path("name").asText())
                    .isEqualTo("propose_sale_plan");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(5).path("name").asText())
                    .isEqualTo("propose_care_record");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(6).path("name").asText())
                    .isEqualTo("propose_feeding_log");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(7).path("name").asText())
                    .isEqualTo("propose_vaccination_record");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(8).path("name").asText())
                    .isEqualTo("propose_growth_record");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(9).path("name").asText())
                    .isEqualTo("propose_cattle_movement");
            assertThat(request.path("tools").path(0).path("functionDeclarations").path(10).path("name").asText())
                    .isEqualTo("no_action");
            assertThat(request.path("toolConfig").path("functionCallingConfig").path("mode").asText())
                    .isEqualTo("ANY");
            assertThat(request.path("generationConfig").path("thinkingConfig")
                    .path("thinkingLevel").asText()).isEqualTo("LOW");
            assertThat(request.path("generationConfig").path("maxOutputTokens").asInt()).isEqualTo(2048);
            assertThat(request.path("contents").path(0).path("parts").path(0).path("text").asText())
                    .isEqualTo("Vệ sinh cho BO-01 03/10/2026 lúc 08:30");
            assertThat(request.path("contents").toString())
                    .doesNotContain("farmId", "conversationId", "\"cattleId\":");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void opensCircuitAfterRepeatedProviderFailuresWithoutSendingAnotherRequest() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/draft", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(503, -1);
            exchange.close();
        });
        server.start();
        try {
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/draft");
            GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(new ObjectMapper(),
                    new GeminiActionDraftDecoder(), "test-key", "test-model",
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(), endpoint);
            for (int attempt = 0; attempt < 6; attempt++) {
                assertThatThrownBy(() -> planner.plan("Vệ sinh cho BO-01 03/10/2026 lúc 08:30"))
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
        server.createContext("/draft", exchange -> {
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
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/draft");
            GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(new ObjectMapper(),
                    new GeminiActionDraftDecoder(), "test-key", "test-model",
                    HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build(), endpoint);
            assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                    assertThatThrownBy(() -> planner.plan("Vệ sinh cho BO-01 03/10/2026 lúc 08:30"))
                            .isInstanceOfSatisfying(AppException.class,
                                    error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)));
        } finally {
            server.stop(0);
        }
    }
}
