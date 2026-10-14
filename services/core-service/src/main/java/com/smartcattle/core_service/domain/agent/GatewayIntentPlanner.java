package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;
import java.util.List;

@RequiredArgsConstructor
public final class GatewayIntentPlanner implements AgentIntentPlanner {
    private final AiGateway gateway;
    private final GeminiIntentDecoder decoder;
    @Override public AgentIntent plan(String message) { return plan(message, List.of()); }
    @Override public AgentIntent plan(String message, List<String> history) {
        return gateway.generate(AgentModelPrompts.intent(message, history), output -> {
            if (!output.functions().isEmpty()) throw invalid();
            try { return decoder.decodeContent(output.text()); }
            catch (AppException error) { throw invalid(); }
        });
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
