package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;
import com.smartcattle.core_service.domain.agent.api.AgentIntent;
import com.smartcattle.core_service.domain.agent.planning.AgentActionDraftChoice;
import com.smartcattle.core_service.domain.agent.planning.GatewayActionDraftPlanner;
import com.smartcattle.core_service.domain.agent.planning.GatewayAdviceGenerator;
import com.smartcattle.core_service.domain.agent.planning.GatewayIntentPlanner;
import com.smartcattle.core_service.domain.agent.planning.GeminiActionDraftDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiAdviceDecoder;
import com.smartcattle.core_service.domain.agent.planning.GeminiIntentDecoder;

import com.fasterxml.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.integration.ai.AiProviderFailure;
import com.smartcattle.core_service.integration.ai.gateway.RoutingAiGateway;
import com.smartcattle.core_service.integration.ai.gateway.AiAttemptObserver;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import org.junit.jupiter.api.Test;
import java.time.Duration;
import java.util.List;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import static com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.*;
import static org.assertj.core.api.Assertions.*;

class GatewayAgentRegressionTest {
    private final Route route = new Route(Provider.OPENAI, "fixture", Duration.ofSeconds(1), 1);
    private RoutingAiGateway gateway(ProviderCall call) {
        return new RoutingAiGateway(Map.of(Capability.INTENT, List.of(route), Capability.ACTION_DRAFT, List.of(route),
                Capability.ADVICE, List.of(route)), Duration.ofSeconds(2), false, call, AiAttemptObserver.noop());
    }
    @Test void intentUsesSameStrictDecoderAndRetainsHistoryBounds() {
        try (var gateway = gateway((route, input) -> {
            assertThat(input.user()).contains("Current request:", "previous").hasSizeLessThanOrEqualTo(2000);
            return new GenerationOutput("{\"kind\":\"READ\",\"toolName\":\"barn.list\",\"arguments\":{}}", List.of(), null, null);
        })) {
            var planner = new GatewayIntentPlanner(gateway, new GeminiIntentDecoder(new ObjectMapper()));
            assertThat(planner.plan("list barns", List.of("previous"))).isEqualTo(new AgentIntent("barn.list", null, null));
        }
    }
    @Test void duplicateJsonKeysAndInventedAuthorityRemainRejected() {
        for (String json : List.of("{\"kind\":\"READ\",\"kind\":\"ADVICE\",\"toolName\":\"barn.list\",\"arguments\":{}}",
                "{\"kind\":\"READ\",\"toolName\":\"barn.list\",\"arguments\":{\"farmId\":\"spoofed\"}}")) {
            try (var gateway = gateway((route, input) -> new GenerationOutput(json, List.of(), null, null))) {
                assertThatThrownBy(() -> new GatewayIntentPlanner(gateway, new GeminiIntentDecoder(new ObjectMapper())).plan("list barns"))
                        .isInstanceOf(AiProviderFailure.class);
            }
        }
    }
    @Test void actionRemainsTypedDraftWithNoExecutableCallbacks() {
        try (var gateway = gateway((route, input) -> {
            assertThat(input.functions()).hasSize(11);
            assertThat(input.functions().stream().map(FunctionDeclaration::name))
                    .contains("propose_growth_record", "propose_cattle_movement");
            assertThat(input.functions().stream().map(FunctionDeclaration::name)).doesNotContain("approve", "execute", "confirm");
            assertThat(input.functions().getFirst().inputSchema()).doesNotContain("\"STRING\"", "\"OBJECT\"");
            return new GenerationOutput(null, List.of(new FunctionDraft("no_action", "{\"reason\":\"UNSUPPORTED\"}")), null, null);
        })) {
            assertThat(new GatewayActionDraftPlanner(gateway, new GeminiActionDraftDecoder()).plan("delete everything"))
                    .isEqualTo(new AgentActionDraftChoice.NoAction(AgentActionDraftChoice.Reason.UNSUPPORTED, null));
        }
    }
    @Test void adviceKeepsGroundingAndMedicalGuards() {
        AgentAdviceGrounding projection = new AgentAdviceGrounding();
        AdviceRequest request = new AdviceRequest("explain care limits", "en", projection.general());
        for (String paragraph : List.of("Review recorded observations before drawing conclusions.", "Inject ivermectin 5 ml")) {
            String json = "{\"paragraphs\":[\"" + paragraph + "\"],\"factIds\":[],\"guidanceCodes\":[]}";
            try (var gateway = gateway((route, input) -> {
                assertThat(input.user()).contains("GENERAL").doesNotContain("credentials", "source");
                assertThat(input.system()).doesNotContain("the health book for observations");
                var paragraphs = JsonMapper.builder().build().readTree(input.outputSchema()).at("/properties/paragraphs");
                assertThat(paragraphs.path("maxItems").asInt()).isEqualTo(2);
                assertThat(paragraphs.at("/items/maxLength").asInt()).isEqualTo(260);
                return new GenerationOutput(json, List.of(), null, null);
            })) {
                var generator = new GatewayAdviceGenerator(gateway, projection, new GeminiAdviceDecoder());
                if (paragraph.startsWith("Inject")) assertThatThrownBy(() -> generator.generate(request)).isInstanceOf(AiProviderFailure.class);
                else assertThat(generator.generate(request).paragraphs()).containsExactly(paragraph);
            }
        }
    }
    @Test void explicitStepCountAppliesToTheCurrentGeneralQuestionOnly() {
        var projection = new AgentAdviceGrounding();
        for (String prompt : List.of("Gợi ý hai bước ngắn.", "Suggest two short steps.", "Giải thích bước 2",
                "Previous general answer: two steps\nCurrent question:\nExplain the second step")) {
            try (var gateway = gateway((route, input) -> {
                var paragraphs = JsonMapper.builder().build().readTree(input.outputSchema()).at("/properties/paragraphs");
                int min = prompt.startsWith("Gợi") || prompt.startsWith("Suggest") ? 2 : 1;
                assertThat(paragraphs.path("minItems").asInt()).isEqualTo(min);
                return new GenerationOutput("""
                        {"paragraphs":["Keep dry.","Check daily."],"factIds":[],"guidanceCodes":[]}
                        """, List.of(), null, null);
            })) {
                new GatewayAdviceGenerator(gateway, projection, new GeminiAdviceDecoder())
                        .generate(new AdviceRequest(prompt, "en", projection.general()));
            }
        }
    }

    @Test void invalidInputNeverDispatches() {
        AtomicInteger calls = new AtomicInteger();
        try (var gateway = gateway((route, input) -> { calls.incrementAndGet(); return null; })) {
            assertThatThrownBy(() -> new GatewayIntentPlanner(gateway, new GeminiIntentDecoder(new ObjectMapper())).plan(" "))
                    .isInstanceOf(AiProviderFailure.class);
            assertThatThrownBy(() -> new GatewayActionDraftPlanner(gateway, new GeminiActionDraftDecoder()).plan("bad\0input"))
                    .isInstanceOf(AiProviderFailure.class);
            var tooMany = new GenerationRequest(Capability.ACTION_DRAFT, "System", "User", null,
                    Collections.nCopies(12, new FunctionDeclaration("no_action", "Fixture", "{}")));
            assertThatThrownBy(() -> gateway.generate(tooMany, output -> output))
                    .isInstanceOf(GatewayAttemptFailure.class);
            assertThat(calls).hasValue(0);
        }
    }
}
