package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentPlanner;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class GeminiPlannerTimeoutTest {
    @ParameterizedTest(name = "actionDraft={0}")
    @ValueSource(booleans = {false, true})
    void timesOutWhenProviderSendsHeadersButStallsBody(boolean actionDraft) throws Exception {
        CountDownLatch releaseBody = new CountDownLatch(1);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/generate", exchange -> {
            exchange.getRequestBody().readAllBytes();
            exchange.sendResponseHeaders(200, 0);
            try {
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                releaseBody.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        try {
            ObjectMapper json = new ObjectMapper();
            URI endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/generate");
            Supplier<?> call = actionDraft
                    ? () -> new GeminiActionDraftPlanner(json, new GeminiActionDraftDecoder(),
                            "test-key", "test-model", http, endpoint).plan("Schedule routine care")
                    : () -> new GeminiIntentPlanner(json, new GeminiIntentDecoder(json),
                            "test-key", "test-model", http, endpoint).plan("Find cattle SC-01");

            assertTimeoutPreemptively(Duration.ofSeconds(12), () ->
                    assertThatThrownBy(call::get).isInstanceOfSatisfying(AppException.class,
                            error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)));
        } finally {
            releaseBody.countDown();
            server.stop(0);
            http.close();
        }
    }
}
