package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class GatewayActionDraftPlanner implements AgentActionDraftPlanner {
    private final AiGateway gateway;
    private final GeminiActionDraftDecoder decoder;
    @Override public AgentActionDraftChoice plan(String message) {
        return gateway.generate(AgentModelPrompts.draft(message), output -> {
            if (output.functions().size() != 1 || (output.text() != null && !output.text().isBlank())) throw invalid();
            var draft = output.functions().getFirst();
            try { return decoder.decodeFunction(draft.name(), draft.arguments()); }
            catch (AppException error) { throw invalid(); }
        });
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
