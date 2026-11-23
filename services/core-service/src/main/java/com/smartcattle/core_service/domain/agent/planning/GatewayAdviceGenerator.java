package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.integration.ai.AiFailureEvidence;
import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import com.smartcattle.core_service.integration.ai.gateway.GatewayAttemptFailure;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.FailureKind;
import lombok.RequiredArgsConstructor;
import java.util.function.Function;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
import com.smartcattle.core_service.integration.ai.gateway.AiGatewayDtos.GenerationOutput;

@RequiredArgsConstructor
public final class GatewayAdviceGenerator implements AgentAdviceGenerator {
    private final AiGateway gateway;
    private final AgentAdviceGrounding projection;
    private final GeminiAdviceDecoder decoder;
    @Override public GeneratedAdvice generate(AdviceRequest request) {
        return generate(null, request);
    }
    @Override public GeneratedAdvice generate(AiInvocationContext context, AdviceRequest request) {
        Function<GenerationOutput, GeneratedAdvice> decode = output -> {
            if (!output.functions().isEmpty()) throw invalid();
            try { return decoder.decodeContent(output.text(), request.grounding()); }
            catch (AppException error) { throw invalid(); }
        };
        var input = AgentModelPrompts.advice(request, projection);
        return context == null ? gateway.generate(input, decode) : gateway.generate(context, input, decode);
    }
    private static GatewayAttemptFailure invalid() {
        return new GatewayAttemptFailure(FailureKind.STRUCTURED_OUTPUT, AiFailureEvidence.COMPLETE_NO_RESULT);
    }
}
