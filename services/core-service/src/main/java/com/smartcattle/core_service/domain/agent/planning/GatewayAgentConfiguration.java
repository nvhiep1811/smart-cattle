package com.smartcattle.core_service.domain.agent.planning;

import com.smartcattle.core_service.domain.agent.advice.AgentAdviceGrounding;

import com.smartcattle.core_service.integration.ai.gateway.AiGateway;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;

/** OFF preserves legacy transport/constructors; rollback is a flag and restart, not a DB migration. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "app.ai.gateway.enabled", havingValue = "true")
public class GatewayAgentConfiguration {
    @Bean @Primary
    AgentIntentPlanner gatewayIntentPlanner(AiGateway gateway, GeminiIntentDecoder decoder) {
        return new GatewayIntentPlanner(gateway, decoder);
    }
    @Bean @Primary
    AgentActionDraftPlanner gatewayActionDraftPlanner(AiGateway gateway, GeminiActionDraftDecoder decoder) {
        return new GatewayActionDraftPlanner(gateway, decoder);
    }
    @Bean @Primary
    AgentAdviceGenerator gatewayAdviceGenerator(AiGateway gateway, AgentAdviceGrounding projection, GeminiAdviceDecoder decoder) {
        return new GatewayAdviceGenerator(gateway, projection, decoder);
    }
}
