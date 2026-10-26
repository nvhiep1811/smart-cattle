package com.smartcattle.core_service.domain.subscription.usage;

import com.smartcattle.core_service.integration.ai.VisionProperties;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class AiUsageConfiguration {
    @Bean("aiUsageClock")
    public Clock aiUsageClock(AiUsageProperties usage, VisionProperties vision) {
        // Each Gemini call is ten seconds; grounded advice allows planner + generator.
        Duration visionChain = vision.requestTimeout().plus(Duration.ofMinutes(2));
        usage.validateExternalBound(visionChain.compareTo(Duration.ofSeconds(20)) >= 0
                ? visionChain : Duration.ofSeconds(20));
        return Clock.systemUTC();
    }
}
