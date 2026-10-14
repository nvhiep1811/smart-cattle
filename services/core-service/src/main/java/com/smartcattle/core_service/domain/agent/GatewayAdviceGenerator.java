package com.smartcattle.core_service.domain.agent;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;

@RequiredArgsConstructor
public final class GatewayAdviceGenerator implements AgentAdviceGenerator {
    private final AiGateway gateway;
    private final AgentAdviceGrounding projection;
    private final GeminiAdviceDecoder decoder;
    @Override public GeneratedAdvice generate(AdviceRequest request) {
        return gateway.generate(AgentModelPrompts.advice(request, projection), output -> {
            if (!output.functions().isEmpty()) throw invalid();
            try { return decoder.decodeContent(output.text(), request.grounding()); }
            catch (AppException error) { throw invalid(); }
        });
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
