package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.api.AgentIntent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;
import java.util.List;
import java.util.function.Function;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.GenerationOutput;

@RequiredArgsConstructor
public final class GatewayIntentPlanner implements AgentIntentPlanner {
    private final AiGateway gateway;
    private final GeminiIntentDecoder decoder;
    @Override public AgentIntent plan(String message) { return plan(message, List.of()); }
    @Override public AgentIntent plan(String message, List<String> history) {
        return plan(null, message, history);
    }
    @Override public AgentIntent plan(AiInvocationContext context, String message, List<String> history) {
        Function<GenerationOutput, AgentIntent> decode = output -> {
            if (!output.functions().isEmpty()) throw invalid();
            try { return decoder.decodeContent(output.text()); }
            catch (AppException error) { throw invalid(); }
        };
        var request = AgentModelPrompts.intent(message, history);
        return context == null ? gateway.generate(request, decode) : gateway.generate(context, request, decode);
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
