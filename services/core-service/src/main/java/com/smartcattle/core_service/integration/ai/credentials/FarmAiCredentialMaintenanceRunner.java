package com.smartcattle.core_service.integration.ai.credentials;

import com.smartcattle.core_service.domain.ai_settings.service.FarmAiCredentialRewrapService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component @RequiredArgsConstructor @Slf4j
public class FarmAiCredentialMaintenanceRunner implements ApplicationRunner {
    private final FarmAiCredentialProperties properties;
    private final FarmAiCredentialRewrapService service;
    private final Environment environment;
    @Override public void run(ApplicationArguments arguments) {
        if (properties.getMaintenance() == FarmAiCredentialProperties.Maintenance.NONE) return;
        if (environment.getProperty("app.ai.gateway.enabled", Boolean.class, false))
            throw new IllegalStateException("Credential maintenance requires Gateway disabled");
        var result = service.rewrapBatch(200);
        log.info("AI credential maintenance: examined={}, rewrapped={}, skipped={}", result.examined(), result.rewrapped(), result.skipped());
    }
}
