package com.smartcattle.core_service.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "app.mcp", name = "enabled", havingValue = "true")
public class McpAccessConfiguration {
    @Bean("mcpUtcClock") Clock mcpUtcClock() { return Clock.systemUTC(); }
}
