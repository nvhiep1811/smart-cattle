package com.smartcattle.core_service;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

import static org.assertj.core.api.Assertions.assertThat;

/** One schema per test class, never an existing shared schema or database. */
final class AgentQuotaTestSchema {
    private final String name = "agent_quota_it_" + UUID.randomUUID().toString().replace("-", "");

    void bind(DynamicPropertyRegistry registry) {
        assertThat(System.getenv("SPRING_DATASOURCE_URL")).isEqualTo("jdbc:postgresql://localhost:55432/smartcattle_test");
        registry.add("spring.flyway.default-schema", () -> name);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> name);
        registry.add("spring.datasource.hikari.schema", () -> name);
    }

    void drop(JdbcTemplate jdbc) {
        assertThat(name).matches("agent_quota_it_[a-f0-9]{32}");
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(name);
        jdbc.execute("DROP SCHEMA " + name + " CASCADE");
    }
}
