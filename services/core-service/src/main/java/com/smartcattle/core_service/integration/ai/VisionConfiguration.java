package com.smartcattle.core_service.integration.ai;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import io.micrometer.core.instrument.MeterRegistry;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VisionProperties.class)
public class VisionConfiguration {
    @Bean(destroyMethod = "close")
    public HttpVisionClient visionClient(VisionProperties properties, MeterRegistry registry) {
        return new HttpVisionClient(properties, new VisionScopeMetrics(registry));
    }
}
