package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = {"spring.flyway.default-schema=entitlement_observe_verify",
        "spring.jpa.properties.hibernate.default_schema=entitlement_observe_verify",
        "spring.datasource.hikari.schema=entitlement_observe_verify",
        "app.subscription.entitlements.mode=OBSERVE"})
@AutoConfigureMockMvc
class EntitlementObserveIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry metrics;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm;
    private UUID user;
    private UUID plan;

    @AfterEach void cleanupOnlyOwnedRows() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            if (farm != null) {
                for (String table : new String[]{"operations_audit_logs", "cattle_batch_memberships", "expense_records", "cattle_audit_logs",
                        "cattle_intake_records", "cattle", "cattle_command_receipts", "sync_change_logs",
                        "sync_farm_counters", "farm_subscriptions", "farm_memberships"}) {
                    jdbc.update("DELETE FROM " + table + " WHERE farm_id=?", farm);
                }
                jdbc.update("DELETE FROM farms WHERE id=?", farm);
            }
            if (plan != null) jdbc.update("DELETE FROM service_plans WHERE id=?", plan);
            if (user != null) jdbc.update("DELETE FROM users WHERE id=?", user);
        });
    }

    @Test void observationOfUnavailablePaidCoverageDoesNotRollbackTheCreate() throws Exception {
        String token = owner(); plan = UUID.randomUUID();
        jdbc.update("INSERT INTO service_plans(id,code,name,price) VALUES (?,?,'Observe fixture',10000)", plan, "OBS_" + plan);
        jdbc.update("UPDATE farm_subscriptions SET service_plan_id=?,expires_at=? WHERE farm_id=?",
                plan, Timestamp.from(Instant.parse("2090-01-01T00:00:00Z")), farm);
        double before = deniedCount();
        var response = new AtomicReference<MockHttpServletResponse>();
        assertThatCode(() -> response.set(create(token))).doesNotThrowAnyException();
        assertThat(response.get().getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        assertThat(deniedCount() - before).isEqualTo(1);
    }

    @Test void observationOfUnconfiguredDefaultDoesNotBlockTheCreate() throws Exception {
        String token = owner();
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE is_default=true");
        double before = deniedCount();
        assertThat(create(token).getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        assertThat(deniedCount() - before).isEqualTo(1);
    }

    private String owner() throws Exception {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).isEqualTo("entitlement_observe_verify");
        String name = "observe_" + UUID.randomUUID().toString().replace("-", "");
        var response = mvc.perform(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; })
                .contentType("application/json").content(json.writeValueAsString(Map.of("username", name,
                        "email", name + "@example.test", "password", "StrongPass!123", "farmName", name))))
                .andReturn().getResponse();
        assertThat(response.getStatus()).isEqualTo(201);
        var data = json.readTree(response.getContentAsString()).path("data");
        farm = UUID.fromString(data.at("/user/memberships/0/farmId").asText());
        user = UUID.fromString(data.at("/user/id").asText());
        return data.path("token").asText();
    }

    private MockHttpServletResponse create(String token) throws Exception {
        return mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", "observe-create").contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", "OBSERVE", "breed", "Brahman", "sex", "MALE",
                        "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                        "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andReturn().getResponse();
    }

    private double deniedCount() {
        var counter = metrics.find("smartcattle.subscription.would_deny").tag("reason", "SUBSCRIPTION_POLICY_UNAVAILABLE")
                .tag("target", "ACTIVE_CATTLE").counter();
        return counter == null ? 0 : counter.count();
    }
}
