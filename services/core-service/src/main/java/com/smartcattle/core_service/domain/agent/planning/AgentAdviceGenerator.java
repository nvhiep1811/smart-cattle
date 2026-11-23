package com.smartcattle.core_service.domain.agent.planning;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.api.AgentAdviceDtos.GeneratedAdvice;
import com.smartcattle.core_service.integration.ai.gateway.AiInvocationContext;
public interface AgentAdviceGenerator {
    GeneratedAdvice generate(AdviceRequest request);
    default GeneratedAdvice generate(AiInvocationContext context, AdviceRequest request) {
        context.requireLegacyAllowed(); return generate(request);
    }
}
