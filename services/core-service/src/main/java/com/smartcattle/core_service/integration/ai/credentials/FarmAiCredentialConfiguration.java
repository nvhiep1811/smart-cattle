package com.smartcattle.core_service.integration.ai.credentials;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(FarmAiCredentialProperties.class)
public class FarmAiCredentialConfiguration {
    @Bean FarmAiCredentialCipher farmAiCredentialCipher(FarmAiCredentialProperties properties, Environment environment) {
        if (properties.isEnabled() && !"none".equalsIgnoreCase(environment.getProperty("server.forward-headers-strategy", "none")))
            throw new IllegalStateException("AI credentials require native TLS without forwarded transport");
        return properties.loadCipher();
    }
}
