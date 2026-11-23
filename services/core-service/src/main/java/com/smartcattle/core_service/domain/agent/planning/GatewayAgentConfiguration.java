package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.common.time.BusinessClock;
import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;

import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** All Agent capabilities use the single gateway engine, including the default Gemini route. */
@Configuration(proxyBeanMethods = false)
public class GatewayAgentConfiguration {
    @Bean
    AgentIntentPlanner gatewayIntentPlanner(AiGateway gateway, GeminiIntentDecoder decoder, ObjectProvider<BusinessClock> clock) {
        return new GatewayIntentPlanner(gateway, decoder, clock.getIfAvailable());
    }
    @Bean
    AgentReadAnswerComposer agentReadAnswerComposer(AiGateway gateway) {
        return new AgentReadAnswerComposer(gateway);
    }
    @Bean
    AgentActionDraftPlanner gatewayActionDraftPlanner(AiGateway gateway, GeminiActionDraftDecoder decoder) {
        return new GatewayActionDraftPlanner(gateway, decoder);
    }
    @Bean
    AgentAdviceGenerator gatewayAdviceGenerator(AiGateway gateway, AgentAdviceGrounding projection, GeminiAdviceDecoder decoder) {
        return new GatewayAdviceGenerator(gateway, projection, decoder);
    }
}
