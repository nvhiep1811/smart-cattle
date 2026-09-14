package com.smartcattle.core_service.integration.ai;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(VisionProperties.class)
public class VisionConfiguration {
    @Bean(destroyMethod = "close")
    public HttpVisionClient visionClient(VisionProperties properties) {
        return new HttpVisionClient(properties);
    }
}
