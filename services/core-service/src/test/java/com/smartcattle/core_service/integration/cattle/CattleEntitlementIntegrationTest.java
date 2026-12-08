package com.smartcattle.core_service.integration.cattle;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;

import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase.Readiness;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capacity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.domain.subscription.entitlement.SubscriptionFeatureGuard;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.subscription.entitlements.mode=ENFORCE")
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CattleEntitlementIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanupSchema(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntitlementUsageRepository usage;
    @Autowired SubscriptionFeatureGuard features;

    record Actor(String token, UUID farm, UUID user) {}

    @BeforeEach void configureTestOnlyDefault() {
        assertThat(jdbc.queryForObject("SELECT current_schema()", String.class)).matches("agent_quota_it_[a-f0-9]{32}");
        EntitlementTestFixtures.configureDefaultFormula(jdbc, 50, 10, 31, 7, true);
    }

    @Test void twoCreatesCannotUseLastSlotTwice() throws Exception {
        Actor a = owner(); policy(a, 1L);
        var results = concurrently(() -> create(a, "ONE", "one"), () -> create(a, "TWO", "two"));
        assertThat(results.stream().map(response -> response.getStatus()).toList()).containsExactlyInAnyOrder(201, 409);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isEqualTo(1);
        for (String table : List.of("cattle", "cattle_intake_records", "expense_records",
                "cattle_batch_memberships", "cattle_audit_logs", "cattle_command_receipts", "sync_change_logs")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, a.farm()))
                    .as("exactly one committed create in %s", table).isEqualTo(1);
        }
        assertThat(results.stream().filter(r -> r.getStatus() == 409).findFirst().orElseThrow().getContentAsString())
                .contains("SUBSCRIPTION_LIMIT_EXCEEDED");
    }

    @Test void quotaFailureHasNoSideEffects() throws Exception {
        Actor a = owner(); policy(a, 0L);
        assertThat(create(a, "DENIED", "denied").getStatus()).isEqualTo(409);
        for (String table : List.of("cattle", "cattle_intake_records", "expense_records",
                "cattle_batch_memberships", "cattle_audit_logs", "cattle_command_receipts", "sync_change_logs")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Long.class, a.farm()))
                    .as("no side effect in %s", table).isZero();
        }
    }

    @Test void concurrentMatchingReplayUsesOneCapacitySlot() throws Exception {
        Actor a = owner(); policy(a, 1L);
        var responses = concurrently(() -> create(a, "SAME", "same"), () -> create(a, "SAME", "same"));
        assertThat(responses.stream().map(response -> response.getStatus()).toList()).containsExactly(201, 201);
        assertThat(json.readTree(responses.getFirst().getContentAsString())).isEqualTo(json.readTree(responses.getLast().getContentAsString()));
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, a.farm())).isEqualTo(1);
    }

    @Test void paidAccountCapacitySurvivesGraceButReturnsToFreeAfterwards() throws Exception {
        EntitlementTestFixtures.configureDefaultFormula(jdbc, 1, 10, 0, 0, false);
        Actor a = owner(); policy(a, 3L);
        assertThat(jdbc.update("""
                UPDATE owner_plan_terms
                SET price_vnd=1200000,effective_at=now()-INTERVAL '60 days',expires_at=now()+INTERVAL '30 days'
                WHERE owner_user_id=? AND price_vnd=0
                """, a.user())).isEqualTo(1);
        assertThat(create(a, "PAID", "paid").getStatus()).isEqualTo(201);
        jdbc.update("UPDATE owner_plan_terms SET expires_at=now()-INTERVAL '1 day' WHERE owner_user_id=?", a.user());
        assertThat(create(a, "GRACE", "grace").getStatus()).isEqualTo(201);
        jdbc.update("UPDATE owner_plan_terms SET expires_at=now()-INTERVAL '8 days' WHERE owner_user_id=?", a.user());
        assertThat(create(a, "AFTER", "after").getStatus()).isEqualTo(409);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isEqualTo(2);
    }

    @Test void replayAfterDowngradeReturnsReceiptButNewCapacityIsBlocked() throws Exception {
        Actor a = owner(); policy(a, 1L);
        var first = create(a, "REPLAY", "same"); assertThat(first.getStatus()).isEqualTo(201);
        policy(a, 0L);
        var replay = create(a, "REPLAY", "same");
        assertThat(replay.getStatus()).isEqualTo(201);
        assertThat(json.readTree(replay.getContentAsString())).isEqualTo(json.readTree(first.getContentAsString()));
        assertThat(create(a, "CHANGED", "same").getContentAsString()).contains("CONFLICT");
        assertThat(create(a, "NEW", "new").getStatus()).isEqualTo(409);
        assertThat(activeCount(a)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cattle_command_receipts WHERE farm_id=?", Long.class, a.farm()))
                .isEqualTo(1);
    }

    @Test void missingPolicyFailsClosedWithoutDenyingOwnedReads() throws Exception {
        Actor a = owner();
        var formula = jdbc.queryForMap("SELECT formula::text AS formula,formula_revision FROM service_plans WHERE is_default");
        jdbc.update("DELETE FROM owner_plan_terms WHERE owner_user_id=?", a.user());
        jdbc.update("UPDATE service_plans SET formula=NULL,formula_revision=0 WHERE is_default");
        try {
            var denied = create(a, "MISSING", "missing");
            assertThat(denied.getStatus()).isEqualTo(503);
            assertThat(denied.getContentAsString()).contains("SUBSCRIPTION_POLICY_UNAVAILABLE");
            call(as(get("/cattle"), a), null, 200);
            assertThat(activeCount(a)).isZero();
        } finally {
            jdbc.update("UPDATE service_plans SET formula=?::jsonb,formula_revision=? WHERE is_default",
                    formula.get("formula"), formula.get("formula_revision"));
        }
    }

    @Test void historicalAndDeletedCattleReleaseActiveCapacity() throws Exception {
        Actor a = owner(); policy(a, 1L);
        String exited = json.readTree(create(a, "EXIT", "exit-c").getContentAsString()).at("/data/id").asText();
        call(as(post("/cattle-exits"), a).header("Idempotency-Key", "exit"),
                Map.of("cattleId", exited, "exitType", "DEATH", "exitedAt", "2026-09-01T10:00:00", "reason", "Recorded exit"), 201);
        String sold = json.readTree(create(a, "SALE", "sale-c").getContentAsString()).at("/data/id").asText();
        JsonNode preview = call(as(post("/sale-transactions/preview"), a).header("Idempotency-Key", "preview"),
                Map.of("soldAt", "2026-09-02T10:00:00", "items", List.of(Map.of("cattleId", sold, "actualWeightKg", 300, "pricePerKg", 1000))), 201);
        call(as(post("/sale-transactions/confirm"), a).header("Idempotency-Key", "confirm"), Map.of("previewId", preview.path("id").asText()), 201);
        String deleted = json.readTree(create(a, "DELETE", "delete-c").getContentAsString()).at("/data/id").asText();
        call(as(delete("/cattle/" + deleted), a).header("Idempotency-Key", "delete"), null, 200);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isZero();
        assertThat(create(a, "AVAILABLE", "available").getStatus()).isEqualTo(201);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isEqualTo(1);
        call(as(get("/cattle/" + exited), a), null, 200);
        call(as(get("/cattle/" + sold), a), null, 200);
    }

    @Test void overCapacityPreservesEditCareReadAndDecrease() throws Exception {
        Actor a = owner(); policy(a, 2L);
        String cow = json.readTree(create(a, "FIRST", "first").getContentAsString()).at("/data/id").asText();
        String unused = json.readTree(create(a, "SECOND", "second").getContentAsString()).at("/data/id").asText();
        policy(a, 0L);
        call(as(get("/cattle/" + cow), a), null, 200);
        call(as(patch("/cattle/" + cow), a).header("Idempotency-Key", "edit"), Map.of("note", "Correction"), 200);
        call(as(post("/care-records"), a).header("Idempotency-Key", "care"),
                Map.of("cattleId", cow, "performedAt", "2026-09-01T09:00:00", "content", "Routine care", "result", "Completed"), 201);
        call(as(post("/cattle/" + cow + "/growth-records"), a).header("Idempotency-Key", "weight"),
                Map.of("measuredAt", "2026-09-02T09:00:00", "weightKg", 250), 201);
        call(as(delete("/cattle/" + unused), a).header("Idempotency-Key", "decrease"), null, 200);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isEqualTo(1);
        assertThat(create(a, "BLOCKED", "blocked").getStatus()).isEqualTo(409);
    }

    @Test void tenantAndRoleChecksStillPrecedePolicyAndReplay() throws Exception {
        Actor a = owner(), b = owner(); policy(a, 0L); policy(b, 1L);
        assertThat(create(b, "FOREIGN", "other").getStatus()).isEqualTo(201);
        var forbidden = mvc.perform(post("/cattle").header("Authorization", "Bearer " + a.token())
                .header("X-Farm-Id", b.farm()).header("Idempotency-Key", "cross").contentType("application/json")
                .content(json.writeValueAsString(cattle("CROSS")))).andReturn().getResponse();
        assertThat(forbidden.getStatus()).isEqualTo(403);
        assertThat(forbidden.getContentAsString()).doesNotContain("policy", "activeCattle", b.farm().toString());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", b.farm());
        assertThat(create(b, "FOREIGN", "other").getStatus()).isEqualTo(403);
        assertThat(usage.count(a.farm(), Instant.now()).activeCattle()).isZero();
        assertThat(usage.count(b.farm(), Instant.now()).activeCattle()).isEqualTo(1);
    }

    @Test void positiveIncreaseRequiresAnExistingTransaction() throws Exception {
        Actor a = owner(); policy(a, 1L);
        assertThatThrownBy(() -> features.requireIncrease(a.farm(), Capacity.ACTIVE_CATTLE, 1))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test void workersAndPendingInvitationsCountOnceWithStrictExpiry() throws Exception {
        Actor farmOwner = owner(), worker = owner();
        UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')",
                membership, farmOwner.farm(), worker.user());
        Instant boundary = Instant.parse("2090-01-01T00:00:00Z");
        assertThat(usage.count(farmOwner.farm(), boundary).workerSeats()).isEqualTo(1);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", worker.user());
        assertThat(usage.count(farmOwner.farm(), boundary).workerSeats()).isZero();
        jdbc.update("""
                INSERT INTO farm_worker_invitations(id,farm_id,membership_id,user_id,token_hash,token_expires_at,
                    email_key,status,created_at,updated_at) VALUES (?,?,?,?,?,?,?,'PENDING',?,?)
                """, UUID.randomUUID(), farmOwner.farm(), membership, worker.user(), "a".repeat(64), Timestamp.from(boundary),
                "usage-test-" + membership, Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        assertThat(usage.count(farmOwner.farm(), boundary.minusSeconds(1)).workerSeats()).isEqualTo(1);
        jdbc.update("UPDATE users SET enabled=true WHERE id=?", worker.user());
        assertThat(usage.count(farmOwner.farm(), boundary.minusSeconds(1)).workerSeats()).isEqualTo(1);
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", worker.user());
        assertThat(usage.count(farmOwner.farm(), boundary).workerSeats()).isZero();
        jdbc.update("UPDATE farm_worker_invitations SET status='REVOKED' WHERE membership_id=?", membership);
        assertThat(usage.count(farmOwner.farm(), boundary.minusSeconds(1)).workerSeats()).isZero();
        jdbc.update("UPDATE farm_worker_invitations SET status='PENDING' WHERE membership_id=?", membership);
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", membership);
        assertThat(usage.count(farmOwner.farm(), boundary.minusSeconds(1)).workerSeats()).isZero();
    }

    @Test void foreignInvitationCannotReserveALocalSeat() throws Exception {
        Actor a = owner(), b = owner(); UUID membership = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", membership, a.farm(), b.user());
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", b.user());
        jdbc.update("""
                INSERT INTO farm_worker_invitations(id,farm_id,membership_id,user_id,token_hash,token_expires_at,
                    email_key,status,created_at,updated_at) VALUES (?,?,?,?,?,?,?,'PENDING',?,?)
                """, UUID.randomUUID(), b.farm(), membership, b.user(), "b".repeat(64), Timestamp.from(Instant.parse("2090-01-01T00:00:00Z")),
                "foreign-usage-" + membership, Timestamp.from(Instant.now()), Timestamp.from(Instant.now()));
        assertThat(usage.count(a.farm(), Instant.now()).workerSeats()).isZero();
    }

    Actor owner() throws Exception {
        String name = "quota_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = call(post("/test/farms").with(r -> { r.setRemoteAddr(name); return r; }),
                Map.of("username", name, "email", name + "@example.test", "password", "StrongPass!123", "farmName", name), 201);
        return new Actor(data.path("token").asText(), UUID.fromString(data.at("/user/memberships/0/farmId").asText()),
                UUID.fromString(data.at("/user/id").asText()));
    }

    private void policy(Actor a, long quota) {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, a.farm());
            assertThat(jdbc.update("""
                    UPDATE owner_plan_terms SET
                        policy_snapshot=jsonb_set(policy_snapshot,'{limits,activeCattle}',to_jsonb(?::bigint)),
                        herd_size=greatest(1,?::int)
                    WHERE owner_user_id=? AND price_vnd=0 AND converted_at IS NULL
                    """, quota, quota, a.user())).isEqualTo(1);
        });
    }

    private long activeCount(Actor a) {
        return jdbc.queryForObject("SELECT count(*) FROM cattle WHERE farm_id=? AND status='ACTIVE' AND deleted_at IS NULL", Long.class, a.farm());
    }

    private Map<String, Object> cattle(String code) {
        return new HashMap<>(Map.of("code", code, "breed", "Brahman", "sex", "MALE", "birthDate", "2024-01-01",
                "source", "Purchased", "entryDate", "2026-01-01", "purchasePrice", 1000,
                "initialWeightKg", 200, "initialHealthStatus", "HEALTHY"));
    }

    private MockHttpServletResponse create(Actor a, String code, String key) throws Exception {
        return mvc.perform(as(post("/cattle"), a).header("Idempotency-Key", key).contentType("application/json")
                .content(json.writeValueAsString(cattle(code)))).andReturn().getResponse();
    }

    private MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder r, Actor a) {
        return r.header("Authorization", "Bearer " + a.token()).header("X-Farm-Id", a.farm());
    }

    private JsonNode call(MockHttpServletRequestBuilder r, Object body, int expected) throws Exception {
        if (body != null) r.contentType("application/json").content(json.writeValueAsString(body));
        return json.readTree(mvc.perform(r).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString()).path("data");
    }

    private <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var gate = new CountDownLatch(1);
            var a = pool.submit(() -> { gate.await(); return first.call(); });
            var b = pool.submit(() -> { gate.await(); return second.call(); });
            gate.countDown();
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }
}
