package com.smartcattle.core_service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import com.smartcattle.core_service.domain.auth.service.PasswordService;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import java.util.LinkedHashMap;

/** Explicit local fixture, never executed by the normal build and never targets public. */
@EnabledIfSystemProperty(named = "phase1c.demo", matches = "true")
@SpringBootTest(properties = {
        "spring.flyway.default-schema=phase1c_demo",
        "spring.jpa.properties.hibernate.default_schema=phase1c_demo",
        "spring.datasource.hikari.schema=phase1c_demo",
        "spring.data.redis.database=14"
})
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Transactional
class Phase1CDemoSeedTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordService encoder;

    @Test void seedExplicitLocalDemo() throws Exception {
        assertThat(jdbc.queryForObject("select current_schema()", String.class)).isEqualTo("phase1c_demo");
        String password = System.getenv("SMARTCATTLE_DEMO_PASSWORD");
        assertThat(password).as("Set SMARTCATTLE_DEMO_PASSWORD; no default credentials are provided")
                .isNotNull().hasSizeBetween(8, 72);
        assertThat(jdbc.queryForObject("select count(*) from users", Integer.class))
                .as("Demo schema must be empty; this fixture never replaces existing users").isZero();

        JsonNode auth = json.readTree(mvc.perform(post("/onboarding/farms")
                .contentType("application/json").content(json.writeValueAsString(Map.of(
                        "username", "demo_owner", "email", "demo_owner@example.test", "password", password,
                        "displayName", "Demo Owner", "farmName", "SmartCattle Demo"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        String farm = auth.path("user").path("memberships").get(0).path("farmId").asText();
        String token = auth.path("token").asText();

        // Staff-management API belongs to a later phase. Only the demo identity uses direct SQL.
        UUID worker = UUID.randomUUID();
        jdbc.update("insert into users(id,username,email,password,display_name,role,enabled,created_at) "
                        + "values (?,?,?,?,?,'ROLE_WORKER',true,current_timestamp)", worker,
                "demo_worker", "demo_worker@example.test", encoder.encode(password), "Demo Worker");
        jdbc.update("insert into farm_memberships(id,farm_id,user_id,farm_role,status) "
                + "values (?,?,?,'FIELD_WORKER','ACTIVE')", UUID.randomUUID(), UUID.fromString(farm), worker);

        JsonNode barnA = create("/barns", token, farm, Map.of("name", "Barn A", "capacity", 10, "status", "ACTIVE"));
        JsonNode barnB = create("/barns", token, farm, Map.of("name", "Barn B", "capacity", 10, "status", "ACTIVE"));
        LocalDate entry = LocalDate.now().minusDays(30);
        JsonNode batch = create("/production-batches", token, farm,
                Map.of("name", "Demo batch", "startDate", entry.toString(), "status", "ACTIVE"));
        for (int i = 1; i <= 3; i++) {
            var body = new LinkedHashMap<String, Object>();
            body.put("code", "DEMO-00" + i);
            body.put("breed", "Brahman");
            body.put("sex", "MALE");
            body.put("estimatedAgeMonths", 12);
            body.put("source", "Demo supplier");
            body.put("entryDate", entry.toString());
            body.put("purchasePrice", 15000000);
            body.put("initialWeightKg", 200 + i * 10);
            body.put("initialHealthStatus", "No abnormal signs recorded at intake");
            body.put("barnId", (i == 3 ? barnB : barnA).path("id").asText());
            body.put("productionBatchId", batch.path("id").asText());
            create("/cattle", token, farm, body);
        }
        assertThat(jdbc.queryForObject("select count(*) from cattle", Integer.class)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from cattle_intake_records", Integer.class)).isEqualTo(3);
        boolean persist = Boolean.getBoolean("phase1c.demo.persist");
        if (persist) TestTransaction.flagForCommit();
        else TestTransaction.flagForRollback();
        TestTransaction.end();
        System.out.println(persist
                ? "Demo fixture created in phase1c_demo. Farm: " + farm
                    + "; users: demo_owner, demo_worker. Password and tokens are not logged."
                : "Demo fixture verified and rolled back; no demo users retained.");
    }

    private JsonNode create(String path, String token, String farm, Object body) throws Exception {
        return json.readTree(mvc.perform(post(path).header("Authorization", "Bearer " + token)
                .header("X-Farm-Id", farm).header("Idempotency-Key", UUID.randomUUID())
                .contentType("application/json").content(json.writeValueAsString(body)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }
}
