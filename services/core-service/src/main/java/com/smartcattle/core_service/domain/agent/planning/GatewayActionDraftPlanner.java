package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;
import java.util.function.Function;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.GenerationOutput;

@RequiredArgsConstructor
public final class GatewayActionDraftPlanner implements AgentActionDraftPlanner {
    private final AiGateway gateway;
    private final GeminiActionDraftDecoder decoder;
    @Override public AgentActionDraftChoice plan(String message) {
        return plan(null, message);
    }
    @Override public AgentActionDraftChoice plan(AiInvocationContext context, String message) {
        return executePlan(context, message, AgentDraftPromptContext.empty());
    }
    @Override public AgentActionDraftChoice plan(AiInvocationContext context, String message, AgentDraftPromptContext draftContext) {
        if (draftContext == null || draftContext.isEmpty()) {
            return plan(context, message);
        }
        return executePlan(context, message, draftContext);
    }
    private AgentActionDraftChoice executePlan(AiInvocationContext context, String message, AgentDraftPromptContext draftContext) {
        Function<GenerationOutput, AgentActionDraftChoice> decode = output -> {
            if (output.functions().size() != 1 || (output.text() != null && !output.text().isBlank())) throw invalid();
            var draft = output.functions().getFirst();
            try { return decoder.decodeFunction(draft.name(), draft.arguments()); }
            catch (AppException error) { throw invalid(); }
        };
        var request = (draftContext == null || draftContext.isEmpty())
                ? AgentModelPrompts.draft(message)
                : AgentModelPrompts.draft(message, draftContext);
        return context == null ? gateway.generate(request, decode) : gateway.generate(context, request, decode);
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
