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
        // R2StorageConfiguration bounds each preview PUT at two minutes; Gemini at ten seconds.
        Duration visionChain = vision.requestTimeout().plus(Duration.ofMinutes(2));
        usage.validateExternalBound(visionChain.compareTo(Duration.ofSeconds(10)) >= 0
                ? visionChain : Duration.ofSeconds(10));
        return Clock.systemUTC();
    }
}
