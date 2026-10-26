package com.smartcattle.core_service.testsupport.database;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;

import static org.assertj.core.api.Assertions.assertThat;

/** One schema per test class, never an existing shared schema or database. */
public final class AgentQuotaTestSchema {
    private final String name = "agent_quota_it_" + UUID.randomUUID().toString().replace("-", "");

    public void bind(DynamicPropertyRegistry registry) {
        DedicatedTestDatabase.requireConfiguredTarget();
        registry.add("spring.flyway.default-schema", () -> name);
        registry.add("spring.jpa.properties.hibernate.default_schema", () -> name);
        registry.add("spring.datasource.hikari.schema", () -> name);
    }

    public void drop(JdbcTemplate jdbc) {
        assertThat(name).matches("agent_quota_it_[a-f0-9]{32}");
        assertThat(jdbc.queryForObject("SELECT current_database()", String.class)).isEqualTo("smartcattle_test");
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo(name);
        jdbc.execute("DROP SCHEMA " + name + " CASCADE");
    }
}
