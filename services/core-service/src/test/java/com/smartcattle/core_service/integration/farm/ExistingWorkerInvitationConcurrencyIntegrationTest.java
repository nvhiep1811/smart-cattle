package com.smartcattle.core_service.integration.farm;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementUsageRepository;
import com.smartcattle.core_service.testsupport.ai.AiMeteredAgentHttpTestDatabase;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.FarmWorkerProfileTestFixture;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Real committed farm locks and seat reservations; no provider, mail, or mock authorization. */
@SpringBootTest(properties = {
        "app.farm.existing-worker-invitations-enabled=true",
        "app.subscription.entitlements.mode=ENFORCE"
})
@AutoConfigureMockMvc
@Import(AiMeteredAgentHttpTestDatabase.Readiness.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@Timeout(45)
class ExistingWorkerInvitationConcurrencyIntegrationTest extends FarmWorkerProfileTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntitlementUsageRepository usage;

    @BeforeEach void defaultTestPolicy() {
        EntitlementTestFixtures.configure(jdbc,
                jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default", UUID.class));
    }

    @Test void twoConcurrentInvitationsCannotReserveTheLastSeatTwice() throws Exception {
        Actor a = owner(), b = owner(), first = worker(a), second = worker(a);
        policy(b, 1);
        var outcomes = concurrently(() -> issue(b, first), () -> issue(b, second));
        assertThat(outcomes.stream().map(MockHttpServletResponse::getStatus).toList())
                .containsExactlyInAnyOrder(202, 409);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND farm_role='FIELD_WORKER'",
                Integer.class, b.farm())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_membership_invitations WHERE farm_id=? AND status='PENDING'",
                Integer.class, b.farm())).isEqualTo(1);
    }

    @Test void concurrentAcceptanceConsumesOneReservationAndCreatesOneMembership() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        policy(b, 1);
        var issued = issue(b, worker);
        assertThat(issued.getStatus()).isEqualTo(202);
        String code = json.readTree(issued.getContentAsString()).at("/data/code").asString();
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        var outcomes = concurrently(() -> accept(worker, code), () -> accept(worker, code));
        assertThat(outcomes.stream().map(MockHttpServletResponse::getStatus).toList()).containsOnly(200);
        assertThat(json.readTree(outcomes.get(0).getContentAsString()).path("data"))
                .isEqualTo(json.readTree(outcomes.get(1).getContentAsString()).path("data"));
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND user_id=?",
                Integer.class, b.farm(), worker.user())).isEqualTo(1);
    }

    @Test void ownerRevokedWhileAcceptanceWaitsForTheFarmLockCannotAddTheWorker() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        var issued = issue(b, worker);
        assertThat(issued.getStatus()).isEqualTo(202);
        String code = json.readTree(issued.getContentAsString()).at("/data/code").asString();
        try (var executor = Executors.newSingleThreadExecutor()) {
            var pending = new TransactionTemplate(transactions).execute(tx -> {
                int blocker = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, b.farm());
                var future = executor.submit(() -> accept(worker, code));
                await().atMost(Duration.ofSeconds(10)).until(() -> {
                    return Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                                AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                            """, Boolean.class, blocker));
                });
                jdbc.update("UPDATE farm_memberships SET status='DISABLED',version=version+1 WHERE id=?", b.membership());
                return future;
            });
            assertThat(pending.get(15, TimeUnit.SECONDS).getStatus()).isEqualTo(403);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND user_id=?",
                Integer.class, b.farm(), worker.user())).isZero();
    }

    @Test void concurrentRevokeAndAcceptNeverLeaveAPartiallyCreatedMembership() throws Exception {
        Actor a = owner(), b = owner(), worker = worker(a);
        policy(b, 1);
        var issued = issue(b, worker);
        assertThat(issued.getStatus()).isEqualTo(202);
        var data = json.readTree(issued.getContentAsString()).path("data");
        String code = data.path("code").asString();
        var outcomes = concurrently(() -> accept(worker, code), () -> mvc.perform(
                delete("/farms/{farm}/worker-invitations/{id}", b.farm(), data.path("id").asString())
                        .header("Authorization", b.bearer()).header("X-Farm-Id", b.farm()))
                .andReturn().getResponse());
        assertThat(outcomes.get(1).getStatus()).isEqualTo(200);
        assertThat(outcomes.get(0).getStatus()).isIn(200, 400);
        int accepted = outcomes.get(0).getStatus() == 200 ? 1 : 0;
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_memberships WHERE farm_id=? AND user_id=?",
                Integer.class, b.farm(), worker.user())).isEqualTo(accepted);
        assertThat(usage.count(b.farm(), Instant.now()).workerSeats()).isEqualTo(accepted);
    }

    private MockHttpServletResponse issue(Actor owner, Actor worker) throws Exception {
        String username = (String) accountRow(worker.user()).get("username");
        return mvc.perform(post("/farms/{farm}/worker-invitations", owner.farm())
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", owner.bearer()).header("X-Farm-Id", owner.farm())
                        .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("channel", "CODE", "intent", "JOIN", "username", username))))
                .andReturn().getResponse();
    }

    private MockHttpServletResponse accept(Actor worker, String code) throws Exception {
        return mvc.perform(post("/account/worker-invitations/accept")
                        .with(request -> { request.setRemoteAddr(UUID.randomUUID().toString()); return request; })
                        .header("Authorization", worker.bearer()).contentType("application/json")
                        .content(json.writeValueAsString(Map.of("code", code))))
                .andReturn().getResponse();
    }

    private void policy(Actor owner, long seats) {
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Invitation seat fixture',10000,'VND',1,'ACTIVE')
                """, plan, "INV_" + plan);
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,
                    policy_snapshot,policy_revision,policy_origin) VALUES (?,?,?,?,?,?::jsonb,1,'EXPLICIT')
                """, UUID.randomUUID(), owner.farm(), plan, Timestamp.from(Instant.now().minusSeconds(60)),
                Timestamp.from(Instant.parse("2090-01-01T00:00:00Z")),
                "{\"schemaVersion\":1,\"capabilities\":[],\"limits\":{\"activeCattle\":50,\"workerSeats\":" + seats + "}}");
    }

    private <T> List<T> concurrently(Callable<T> first, Callable<T> second) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var start = new CountDownLatch(1);
            var a = pool.submit(() -> { start.await(); return first.call(); });
            var b = pool.submit(() -> { start.await(); return second.call(); });
            start.countDown();
            return List.of(a.get(15, TimeUnit.SECONDS), b.get(15, TimeUnit.SECONDS));
        }
    }
}
