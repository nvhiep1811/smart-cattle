package com.smartcattle.core_service.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import static org.assertj.core.api.Assertions.assertThat;

/** Parses the shipped defaults, without resolving imports or opening a developer dotenv file. */
class ApplicationYamlDefaultsTest {
    @Test void shippedYamlCanBeLoadedBySpringWithoutDuplicateKeys() throws Exception {
        var sources = new YamlPropertySourceLoader().load("shipped-defaults", new ClassPathResource("application.yaml"));
        assertThat(sources).isNotEmpty();
        assertThat(sources.stream().anyMatch(source -> source.containsProperty("app.payments.recovery.enabled"))).isTrue();
    }
}
