package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.agent.planning.GatewayIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiAttemptObserver;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.RoutingAiGateway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/** Real router and strict Agent decoder behind the existing HTTP/admission workflow, no live provider. */
class AiGatewayQuotaIntegrationTest extends AiMeteredAgentHttpTestDatabase {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    private RoutingAiGateway gateway(ProviderCall call) {
        var primary = new Route(Provider.OPENAI, "fixture-primary", Duration.ofSeconds(1), 1);
        var fallback = new Route(Provider.GEMINI, "fixture-fallback", Duration.ofSeconds(1), 1);
        return new RoutingAiGateway(Map.of(Capability.INTENT, List.of(primary, fallback)),
                Duration.ofSeconds(2), true, call, AiAttemptObserver.noop());
    }
    private void useGateway(RoutingAiGateway gateway) {
        var realPlanner = new GatewayIntentPlanner(gateway, new GeminiIntentDecoder(new ObjectMapper()));
        when(planner.plan(anyString(), anyList())).thenAnswer(call -> realPlanner.plan(call.getArgument(0), call.getArgument(1)));
    }
    private GenerationOutput readBarns() {
        return new GenerationOutput("{\"kind\":\"READ\",\"toolName\":\"barn.list\",\"arguments\":{}}", List.of(), 7, 3);
    }

    @Test void twoProviderAttemptsConsumeOneBusinessUseAndReplayDoesNotDispatchAgain() throws Exception {
        policy(1, true);
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway((route, input) -> {
            calls.incrementAndGet();
            if (route.provider() == Provider.OPENAI) throw new GatewayAttemptFailure(FailureKind.RATE_LIMIT, AiFailureEvidence.COMPLETE_NO_RESULT);
            return readBarns();
        })) {
            useGateway(gateway);
            String key = key();
            var first = message(key, "Danh sách chuồng", 201).path("data");
            assertThat(message(key, "Danh sách chuồng", 201).path("data")).isEqualTo(first);
            assertThat(counter("used")).isEqualTo(1);
            assertThat(counter("reserved")).isZero();
            assertThat(calls).hasValue(2);
            assertThat(message(key(), "Yêu cầu khác", 409).path("code").asString()).isEqualTo("AI_USAGE_LIMIT_EXCEEDED");
            assertThat(calls).hasValue(2);
        }
    }

    @Test void invalidStructuredPrimaryCanFallbackWithoutDoubleCharge() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway((route, input) -> {
            calls.incrementAndGet();
            return route.provider() == Provider.OPENAI
                    ? new GenerationOutput("{\"kind\":\"READ\",\"kind\":\"ADVICE\",\"toolName\":\"barn.list\",\"arguments\":{}}", List.of(), 7, 3)
                    : readBarns();
        })) {
            useGateway(gateway);
            String key = key();
            message(key, "Danh sách chuồng", 201);
            message(key, "Danh sách chuồng", 201);
            assertThat(counter("used")).isEqualTo(1);
            assertThat(counter("reserved")).isZero();
            assertThat(calls).hasValue(2);
        }
    }

    @Test void unknownPrimaryThenNoDispatchFallbackRetainsReservationAndDoesNotRetry() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway((route, input) -> {
            calls.incrementAndGet();
            throw new GatewayAttemptFailure(route.provider() == Provider.OPENAI ? FailureKind.TIMEOUT : FailureKind.BUSY,
                    route.provider() == Provider.OPENAI ? AiFailureEvidence.UNKNOWN : AiFailureEvidence.NO_DISPATCH);
        })) {
            useGateway(gateway);
            String key = key();
            message(key, "Danh sách chuồng", 503);
            assertThat(message(key, "Danh sách chuồng", 409).path("code").asString()).isEqualTo("AI_REQUEST_IN_PROGRESS");
            assertThat(counter("used")).isZero();
            assertThat(counter("reserved")).isEqualTo(1);
            assertThat(calls).hasValue(2);
        }
    }
}
