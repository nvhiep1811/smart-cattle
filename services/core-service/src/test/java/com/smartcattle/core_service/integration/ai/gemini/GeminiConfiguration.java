package com.smartcattle.core_service.integration.ai.gemini;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

// Historical test wiring only; production uses DefaultGeminiRouteConfiguration.
public class GeminiConfiguration {
    @Bean(destroyMethod = "close")
    GeminiTransport geminiTransport(@Value("${GEMINI_API_KEY:}") String apiKey,
                                   @Value("${GEMINI_MODEL:gemini-3.6-flash}") String model,
                                   @Value("${app.ai.gemini.connect-timeout:3s}") Duration connectTimeout,
                                   @Value("${app.ai.gemini.request-timeout:10s}") Duration requestTimeout,
                                   @Value("${app.ai.gemini.max-concurrent-calls:8}") int maxConcurrentCalls) {
        return GeminiTransport.create(apiKey, model, connectTimeout, requestTimeout, maxConcurrentCalls);
    }
}
