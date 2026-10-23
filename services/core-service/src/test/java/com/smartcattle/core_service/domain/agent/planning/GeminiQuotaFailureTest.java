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
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiQuotaFailureTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void upstreamQuotaFailureIsSanitizedAndNeverRetriedAutomatically(boolean draft) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        HttpServer provider = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        provider.createContext("/generate", exchange -> {
            requests.incrementAndGet();
            exchange.getRequestBody().readAllBytes();
            byte[] body = """
                    {"error":{"code":429,"status":"RESOURCE_EXHAUSTED",
                      "message":"PRIVATE_PROVIDER_DETAIL PRIVATE_API_KEY PRIVATE_PROMPT",
                      "details":[{"@type":"type.googleapis.com/google.rpc.QuotaFailure",
                        "violations":[{"subject":"PRIVATE_PROJECT","description":"PRIVATE_QUOTA"}]}]}}
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(429, body.length);
            try (var output = exchange.getResponseBody()) {
                output.write(body);
            }
        });
        provider.start();
        try (HttpClient http = HttpClient.newHttpClient()) {
            URI endpoint = URI.create("http://127.0.0.1:" + provider.getAddress().getPort() + "/generate");
            ObjectMapper json = new ObjectMapper();
            Supplier<?> call;
            if (draft) {
                GeminiActionDraftPlanner planner = new GeminiActionDraftPlanner(json,
                        new GeminiActionDraftDecoder(), "PRIVATE_API_KEY", "test-model", http, endpoint);
                call = () -> planner.plan("PRIVATE_PROMPT");
            } else {
                GeminiIntentPlanner planner = new GeminiIntentPlanner(json,
                        new GeminiIntentDecoder(json), "PRIVATE_API_KEY", "test-model", http, endpoint);
                call = () -> planner.plan("PRIVATE_PROMPT");
            }
            assertThatThrownBy(call::get).isInstanceOfSatisfying(AppException.class, error -> {
                assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE);
                assertThat(error.getMessage()).doesNotContain("PRIVATE", "RESOURCE_EXHAUSTED");
                assertThat(error.getCause()).isNull();
            });
            assertThat(requests.get()).isEqualTo(1);
        } finally {
            provider.stop(0);
        }
    }
}
