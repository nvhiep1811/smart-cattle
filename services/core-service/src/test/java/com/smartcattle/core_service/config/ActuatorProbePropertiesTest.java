package com.smartcattle.core_service.config;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

import static org.assertj.core.api.Assertions.assertThat;

class ActuatorProbePropertiesTest {

    @Test
    void readinessChecksDatabaseAndRedisWhileLivenessRemainsIndependent() throws IOException {
        var propertySources = new YamlPropertySourceLoader()
                .load("application", new ClassPathResource("application.yaml"));
        var environment = new StandardEnvironment();
        propertySources.forEach(environment.getPropertySources()::addLast);

        assertThat(environment.getProperty("management.endpoint.health.probes.enabled", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("management.endpoint.health.group.readiness.include"))
                .isEqualTo("readinessState,db,redis");
        assertThat(environment.getProperty("management.endpoint.health.show-details"))
                .isEqualTo("never");
        assertThat(environment.getProperty("management.endpoint.health.show-components"))
                .isEqualTo("never");
        assertThat(environment.containsProperty("management.endpoint.health.group.liveness.include"))
                .isFalse();
    }
}
