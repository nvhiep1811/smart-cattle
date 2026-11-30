package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.time.BusinessClock;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Function;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.GenerationOutput;

public final class GatewayIntentPlanner implements AgentIntentPlanner {
    private static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final AiGateway gateway;
    private final GeminiIntentDecoder decoder;
    private final BusinessClock clock;

    public GatewayIntentPlanner(AiGateway gateway, GeminiIntentDecoder decoder) {
        this(gateway, decoder, () -> LocalDateTime.now(DEFAULT_ZONE));
    }

    public GatewayIntentPlanner(AiGateway gateway, GeminiIntentDecoder decoder, BusinessClock clock) {
        this.gateway = gateway;
        this.decoder = decoder;
        this.clock = clock == null ? () -> LocalDateTime.now(DEFAULT_ZONE) : clock;
    }

    @Override public AgentIntent plan(String message) { return plan(message, List.of()); }
    @Override public AgentIntent plan(String message, List<String> history) {
        return plan(null, message, history);
    }
    @Override public AgentIntent plan(AiInvocationContext context, String message, List<String> history) {
        return plan(context, message, history, List.of());
    }
    @Override public AgentIntent plan(AiInvocationContext context, String message, List<String> history,
                                      List<String> screenContextHints) {
        Function<GenerationOutput, AgentIntent> decode = output -> {
            if (!output.functions().isEmpty()) throw invalid();
            try { return decoder.decodeContent(output.text()); }
            catch (AppException error) { throw invalid(); }
        };
        var request = AgentModelPrompts.intent(message, history, clock.now().toLocalDate(), screenContextHints);
        return context == null ? gateway.generate(request, decode) : gateway.generate(context, request, decode);
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
