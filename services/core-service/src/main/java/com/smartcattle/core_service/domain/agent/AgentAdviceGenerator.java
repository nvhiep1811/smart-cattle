package com.smartcattle.core_service.domain.agent;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
public interface AgentAdviceGenerator {
    GeneratedAdvice generate(AdviceRequest request);
    default GeneratedAdvice generate(AiInvocationContext context, AdviceRequest request) {
        context.requireLegacyAllowed(); return generate(request);
    }
}
