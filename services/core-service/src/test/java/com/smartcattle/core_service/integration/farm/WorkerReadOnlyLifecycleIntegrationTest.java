package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.subscription.entitlements.mode=OFF")
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkerReadOnlyLifecycleIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Test void readOnlyOffboardingHandsOverExistingWorkAndRevokesOnlyTheDepartingFarm() throws Exception {
        Actor a = owner(), b = owner(), departing = worker(a), replacement = worker(a);
        actor(departing.user(), b.farm(), "FIELD_WORKER");
        Map<String, Object> account = accountRow(departing.user());
        JsonNode task = task(a, departing);
        readOnly();
        mvc.perform(post("/farms/{farm}/workers/{member}/offboard", a.farm(), departing.membership())
                .header("Authorization", a.bearer()).header("X-Farm-Id", a.farm()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("expectedVersion", 0, "leftOn", LocalDate.now().toString(),
                        "reason", "RESIGNED", "handoverMembershipId", replacement.membership()))))
                .andExpect(status().isOk());
        assertThat(memberRow(departing.membership()).get("status")).isEqualTo("DISABLED");
        assertThat(accountRow(departing.user())).isEqualTo(account);
        assertThat(jdbc.queryForObject("SELECT assigned_membership_id FROM work_tasks WHERE id=?", UUID.class,
                UUID.fromString(task.path("id").asString()))).isEqualTo(replacement.membership());
        assertThat(jdbc.queryForObject("SELECT version FROM work_tasks WHERE id=?", Long.class,
                UUID.fromString(task.path("id").asString()))).isEqualTo(1L);
        mvc.perform(get("/barns").header("Authorization", departing.bearer()).header("X-Farm-Id", a.farm())).andExpect(status().isForbidden());
        mvc.perform(get("/barns").header("Authorization", departing.bearer()).header("X-Farm-Id", b.farm())).andExpect(status().isOk());
        mvc.perform(patch("/work-tasks/{task}", task.path("id").asString()).header("Authorization", a.bearer())
                .header("X-Farm-Id", a.farm()).header("Idempotency-Key", UUID.randomUUID()).contentType("application/json")
                .content("{\"expectedVersion\":1,\"title\":\"No generic task write\"}"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("SUBSCRIPTION_REQUIRED"));
    }

    @Test void readOnlyCannotChangeWorkerAliasEmploymentOrBarnAssignments() throws Exception {
        Actor a = owner(), worker = worker(a);
        UUID barn = UUID.randomUUID();
        jdbc.update("INSERT INTO barns(id,farm_id,name,capacity,layout_type,status) VALUES (?,?,'Protected assignment',10,'GROUP','ACTIVE')",
                barn, a.farm());
        Map<String, Object> original = memberRow(worker.membership());
        readOnly();
        profile(a, worker.membership(), json.writeValueAsString(Map.of("farmDisplayName", "New unpaid name", "expectedVersion", 0,
                "employmentType", "SEASONAL", "barnIds", new UUID[]{barn})), 403);
        assertThat(memberRow(worker.membership())).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_worker_barns WHERE membership_id=?", Integer.class, worker.membership())).isZero();
        profile(a, worker.membership(), body("Another unpaid alias", 0), 403);
        assertThat(audits(worker.membership())).isZero();
        // A true no-op remains an authorized read; it grants no mutation or version bump.
        profile(a, worker.membership(), body(null, 0), 200);
    }

    private JsonNode task(Actor owner, Actor worker) throws Exception {
        EntitlementTestFixtures.configure(jdbc, jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class));
        LocalDateTime start = LocalDateTime.now().plusDays(2).withNano(0);
        return json.readTree(mvc.perform(post("/work-tasks").header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                .header("Idempotency-Key", UUID.randomUUID()).contentType("application/json").content(json.writeValueAsString(Map.of(
                        "title", "Existing work to hand over", "scheduledAt", start.toString(), "dueAt", start.plusHours(2).toString(),
                        "busyUntil", start.plusHours(1).toString(), "priority", "NORMAL", "assignedMembershipId", worker.membership()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
    }
    private void readOnly() {
        jdbc.update("UPDATE onboarding_policy_cutovers SET phase='ACTIVE',cutoff_at=CURRENT_TIMESTAMP,manifest_sha256=?,captured_farm_count=0,activated_at=CURRENT_TIMESTAMP WHERE singleton", "a".repeat(64));
    }
}
