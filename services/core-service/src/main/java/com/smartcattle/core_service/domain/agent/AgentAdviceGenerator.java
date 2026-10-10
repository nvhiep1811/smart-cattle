package com.smartcattle.core_service.domain.agent;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.AdviceRequest;
import com.smartcattle.core_service.domain.agent.AgentAdviceDtos.GeneratedAdvice;
public interface AgentAdviceGenerator {
    GeneratedAdvice generate(AdviceRequest request);
}
