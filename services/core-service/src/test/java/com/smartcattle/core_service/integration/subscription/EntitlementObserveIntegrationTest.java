package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

@SpringBootTest(properties = "app.subscription.entitlements.mode=OBSERVE")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EntitlementObserveIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MeterRegistry metrics;
    private UUID farm;
    private UUID user;

    @Test void observationOfOwnerCapacityDoesNotRollbackTheCreate() throws Exception {
        String token = owner();
        assertThat(jdbc.update("""
                UPDATE owner_plan_terms SET herd_size=1,
                    policy_snapshot=jsonb_set(policy_snapshot,'{limits,activeCattle}','1')
                WHERE owner_user_id=? AND price_vnd=0 AND converted_at IS NULL
                """, user)).isEqualTo(1);
        assertThat(create(token, "OBSERVE-1").getStatus()).isEqualTo(201);
        double before = deniedCount();
        assertThat(create(token, "OBSERVE-2").getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Long.class, farm)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, farm)).isEqualTo(2);
        assertThat(deniedCount() - before).isEqualTo(1);
    }

    @Test void withinOwnerCapacityDoesNotRecordAWouldDeny() throws Exception {
        String token = owner();
        double before = deniedCount();
        assertThat(create(token, "OBSERVE-OK").getStatus()).isEqualTo(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=?", Long.class, farm)).isEqualTo(1);
        assertThat(deniedCount()).isEqualTo(before);
    }

    private String owner() throws Exception {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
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

    private MockHttpServletResponse create(String token, String code) throws Exception {
        return mvc.perform(post("/cattle").header("Authorization", "Bearer " + token).header("X-Farm-Id", farm)
                .header("Idempotency-Key", code).contentType("application/json")
                .content(json.writeValueAsString(Map.of("code", code, "breed", "Brahman", "sex", "MALE",
                        "birthDate", "2024-01-01", "source", "Purchased", "entryDate", "2026-01-01",
                        "purchasePrice", 1000, "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"))))
                .andReturn().getResponse();
    }

    private double deniedCount() {
        var counter = metrics.find("smartcattle.subscription.would_deny").tag("reason", "SUBSCRIPTION_LIMIT_EXCEEDED")
                .tag("target", "ACTIVE_CATTLE").counter();
        return counter == null ? 0 : counter.count();
    }
}
