package com.smartcattle.core_service.integration.subscription;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.UpdateServicePlanRequest;
import com.smartcattle.core_service.domain.subscription.dto.ChangeServicePlanStatusRequest;
import com.smartcattle.core_service.domain.subscription.service.ServicePlanAdminService;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.sql.SQLException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ServicePlanLifecycleIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void ownedSchema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired ServicePlanAdminService service;
    @Autowired PlatformTransactionManager transactions;

    private void authenticate(User actor) {
        var authentication = new UsernamePasswordAuthenticationToken(actor, null,
                List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(actor.getId(), actor.getTokenVersion(), 0));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void auditFailureRollsBackLifecycleMutation(boolean update) throws Exception {
        UUID id = UUID.randomUUID();
        String name = "f03_audit_" + UUID.randomUUID().toString().replace("-", "");
        User actor = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
        String schema = jdbc.queryForObject("SELECT current_schema()", String.class);
        assertThat(schema).matches("agent_quota_it_[a-f0-9]{32}");
        String constraint = "f03_lifecycle_audit_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE " + schema + ".service_plan_audit_logs ADD CONSTRAINT " + constraint
                + " CHECK (actor_id <> '" + actor.getId() + "'::uuid) NOT VALID");
        try {
            insertCommittedPlan(id);
            UpdateServicePlanRequest request = json.readValue(edit(id, 0), UpdateServicePlanRequest.class);
            // The real administrator passes current authority; only its subsequent audit INSERT fails.
            authenticate(actor);
            assertThatThrownBy(() -> {
                if (update) service.update(id, request);
                else service.changeStatus(id, new ChangeServicePlanStatusRequest(0L, "ACTIVE"));
            }).isInstanceOf(DataIntegrityViolationException.class).satisfies(exception -> {
                Throwable cause = exception;
                while (cause.getCause() != null) cause = cause.getCause();
                assertThat(cause).isInstanceOf(SQLException.class);
                assertThat(((SQLException) cause).getSQLState()).isEqualTo("23514");
                assertThat(cause.getMessage()).contains(constraint);
            });
            new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                assertThat(jdbc.queryForMap("SELECT name,price,status,version FROM service_plans WHERE id=?", id))
                        .containsEntry("name", "Initial").containsEntry("status", "DISABLED").containsEntry("version", 0L);
                assertThat(jdbc.queryForObject("SELECT price FROM service_plans WHERE id=?", Integer.class, id)).isEqualTo(1000);
                assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isZero();
            });
        } finally {
            SecurityContextHolder.clearContext();
            jdbc.execute("ALTER TABLE " + schema + ".service_plan_audit_logs DROP CONSTRAINT " + constraint);
            jdbc.update("DELETE FROM service_plan_audit_logs WHERE plan_id=?", id);
            jdbc.update("DELETE FROM service_plans WHERE id=?", id);
            jdbc.update("DELETE FROM users WHERE id=?", actor.getId());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentMutationWaitsForCommitThenRejectsStaleVersion(boolean competingUpdate) throws Exception {
        UUID id = UUID.randomUUID();
        String name = "concurrent_" + UUID.randomUUID();
        CountDownLatch changed = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger waitingBackend = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        try {
            insertCommittedPlan(id);
            User actor = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                    .password("unused-test-hash").platformRole(PlatformRole.SUPER_ADMIN).build());
            UpdateServicePlanRequest request = json.readValue(edit(id, 0), UpdateServicePlanRequest.class);
            var winner = executor.submit(() -> {
                authenticate(actor);
                try {
                    new TransactionTemplate(transactions).executeWithoutResult(tx -> {
                        service.update(id, request);
                        changed.countDown();
                        try {
                            if (!release.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("Commit gate timed out");
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    });
                } finally { SecurityContextHolder.clearContext(); }
            });
            if (!changed.await(10, TimeUnit.SECONDS)) {
                winner.get(1, TimeUnit.SECONDS);
                throw new AssertionError("Winner did not reach the commit gate");
            }
            var loser = executor.submit(() -> {
                authenticate(actor);
                try {
                    return new TransactionTemplate(transactions).execute(tx -> {
                        jdbc.execute("SET LOCAL lock_timeout = '12s'");
                        waitingBackend.set(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                        if (competingUpdate) service.update(id, request);
                        else service.changeStatus(id, new ChangeServicePlanStatusRequest(0L, "ACTIVE"));
                        return "unexpected success";
                    });
                } catch (AppException exception) {
                    assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
                    return "conflict";
                } finally { SecurityContextHolder.clearContext(); }
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8);
            boolean blocked = false;
            while (System.nanoTime() < deadline && !blocked) {
                if (loser.isDone()) {
                    throw new AssertionError("Contender finished before waiting: " + loser.get(1, TimeUnit.SECONDS));
                }
                blocked = waitingBackend.get() != 0 && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT cardinality(pg_blocking_pids(?)) > 0", Boolean.class, waitingBackend.get()));
                if (!blocked) Thread.sleep(25);
            }
            assertThat(blocked).as("competing transaction actually waits on PostgreSQL lock").isTrue();
            release.countDown();
            winner.get(10, TimeUnit.SECONDS);
            assertThat(loser.get(10, TimeUnit.SECONDS)).isEqualTo("conflict");
            assertThat(jdbc.queryForMap("SELECT name,status,version FROM service_plans WHERE id=?", id))
                    .containsEntry("name", "Updated").containsEntry("status", "DISABLED").containsEntry("version", 1L);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isEqualTo(1);
        } finally {
            release.countDown();
            try {
                executor.shutdown();
                if (!executor.awaitTermination(20, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                    assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
                }
            } finally {
                // Never delete a fixture while a worker can still write to it.
                if (executor.isTerminated()) {
                    jdbc.update("DELETE FROM service_plan_audit_logs WHERE plan_id=?", id);
                    jdbc.update("DELETE FROM service_plans WHERE id=?", id);
                    jdbc.update("DELETE FROM users WHERE username=?", name);
                } else {
                    executor.shutdownNow();
                }
            }
        }
    }

    private void insertCommittedPlan(UUID id) {
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Initial',1000,'VND',1,'DISABLED')
                """, id, "LIFE_" + id.toString().replace("-", "").toUpperCase(Locale.ROOT));
        configureFixturePolicy(id);
    }

    @Test void sameStatusDoesNotChangeVersionOrAudit() throws Exception {
        UUID id = plan(); String admin = token(true);
        mvc.perform(patch(route(id) + "/status").header("Authorization", admin)
                .contentType("application/json").content(state(0, "DISABLED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(0));
        assertThat(jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isZero();
    }

    @Test void rejectsCodeChangeAndInvalidNestedConfigurationWithoutMutation() throws Exception {
        UUID id = plan(); String admin = token(true);
        ObjectNode body = (ObjectNode) json.readTree(edit(id, 0));
        ((ObjectNode) body.get("configuration")).put("code", "CHANGED_CODE");
        mvc.perform(put(route(id)).header("Authorization", admin).contentType("application/json")
                .content(json.writeValueAsString(body))).andExpect(status().isConflict());
        body = (ObjectNode) json.readTree(edit(id, 0));
        ((ObjectNode) body.get("configuration")).put("price", 0);
        mvc.perform(put(route(id)).header("Authorization", admin).contentType("application/json")
                .content(json.writeValueAsString(body))).andExpect(status().isBadRequest());
        body = (ObjectNode) json.readTree(edit(id, 0));
        body.remove("expectedVersion");
        mvc.perform(put(route(id)).header("Authorization", admin).contentType("application/json")
                .content(json.writeValueAsString(body))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id) + "/status").header("Authorization", admin).contentType("application/json")
                .content("{\"status\":\"ACTIVE\"}")).andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT version FROM service_plans WHERE id=?", Long.class, id)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isZero();
    }

    private String token(boolean admin) {
        String name = "life_" + UUID.randomUUID();
        User user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                .password("unused-test-hash").platformRole(admin ? PlatformRole.SUPER_ADMIN : null).build());
        return "Bearer " + tokens.generateToken(user);
    }

    private UUID plan() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Initial',1000,'VND',1,'DISABLED')
                """, id, "LIFE_" + id.toString().replace("-", "").toUpperCase(Locale.ROOT));
        configureFixturePolicy(id);
        return id;
    }

    private void configureFixturePolicy(UUID id) {
        // Explicit fixture only: no production policy/quota is inferred from marketing metadata.
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy_revision=1,
                    entitlement_policy='{"schemaVersion":2,"capabilities":[],"limits":{"activeCattle":null,"workerSeats":null,"aiAgentMonthly":0,"aiVisionMonthly":0}}'::jsonb
                WHERE id=?
                """, id);
    }

    private String route(UUID id) { return "/admin/service-plans/" + id; }

    private String edit(UUID id, long version) throws Exception {
        String code = jdbc.queryForObject("SELECT code FROM service_plans WHERE id=?", String.class, id);
        return json.writeValueAsString(Map.of("expectedVersion", version, "configuration", Map.of(
                "code", code, "name", "Updated", "price", 250000, "currency", "VND",
                "billingPeriodMonths", 3, "features", List.of("REPORTING"), "limits", Map.of("cattle", 50))));
    }

    private String state(long version, String state) throws Exception {
        return json.writeValueAsString(Map.of("expectedVersion", version, "status", state));
    }

    @Test void editsPublishesAndDisablesWithVersionsAndAudit() throws Exception {
        String token = token(true); UUID id = plan();
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 0)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.plan.price").value(250000));
        mvc.perform(patch(route(id) + "/status").header("Authorization", token).contentType("application/json").content(state(1, "ACTIVE")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(2));
        assertThat(mvc.perform(get("/service-plans")).andReturn().getResponse().getContentAsString()).contains(id.toString());
        mvc.perform(patch(route(id) + "/status").header("Authorization", token).contentType("application/json").content(state(2, "DISABLED")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(3));
        assertThat(mvc.perform(get("/service-plans")).andReturn().getResponse().getContentAsString()).doesNotContain(id.toString());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT detail->'before'->'plan'->>'name' FROM service_plan_audit_logs WHERE plan_id=? AND action='UPDATE_DRAFT'", String.class, id)).isEqualTo("Initial");
    }

    @Test void staleVersionCannotOverwriteOrCreateAudit() throws Exception {
        UUID id = plan(); String token = token(true);
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 0))).andExpect(status().isOk());
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 0))).andExpect(status().isConflict());
        mvc.perform(patch(route(id) + "/status").header("Authorization", token).contentType("application/json").content(state(0, "ACTIVE")))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM service_plan_audit_logs WHERE plan_id=?", Integer.class, id)).isEqualTo(1);
    }

    @Test void subscriptionSurvivesDisablingAndPreventsConfigurationChanges() throws Exception {
        UUID id = plan(); UUID farm = UUID.randomUUID(); String token = token(true);
        jdbc.update("UPDATE service_plans SET status='ACTIVE' WHERE id=?", id);
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Subscribed farm')", farm);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) VALUES (?,?,?,'ACTIVE',CURRENT_TIMESTAMP)", UUID.randomUUID(), farm, id);
        mvc.perform(patch(route(id) + "/status").header("Authorization", token).contentType("application/json").content(state(0, "DISABLED")))
                .andExpect(status().isOk());
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 1))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE farm_id=?", String.class, farm)).isEqualTo("ACTIVE");
        jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED' WHERE farm_id=?", farm);
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 1))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT price FROM service_plans WHERE id=?", Integer.class, id)).isEqualTo(1000);
    }

    @Test void pendingPaidOrderPreventsEditingItsPublishedOfferAfterDisabling() throws Exception {
        UUID id = plan();
        String admin = token(true);
        User owner = users.saveAndFlush(User.builder().username("offer_" + UUID.randomUUID())
                .email(UUID.randomUUID() + "@example.test").password("unused-test-hash").build());
        UUID farm = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Offer snapshot farm')", farm);
        jdbc.update("UPDATE service_plans SET status='ACTIVE' WHERE id=?", id);
        jdbc.update("""
                INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,
                    operation,offer,status,created_at,expires_at,provider_order_code,provider_channel,
                    dispatch_token,dispatched_at,provider_request,provider_link)
                VALUES (?,?,?,?,?,0,'PURCHASE',jsonb_build_object('price',1000,'features',jsonb_build_array('ORIGINAL')),
                    'PENDING',now(),now()+interval '15 minutes',nextval('subscription_provider_order_code_seq'),
                    'test-channel',?,now(),'{}'::jsonb,'{}'::jsonb)
                """, UUID.randomUUID(), farm, owner.getId(), UUID.randomUUID().toString(), id, UUID.randomUUID());

        mvc.perform(patch(route(id) + "/status").header("Authorization", admin)
                .contentType("application/json").content(state(0, "DISABLED"))).andExpect(status().isOk());
        mvc.perform(put(route(id)).header("Authorization", admin)
                .contentType("application/json").content(edit(id, 1))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT price FROM service_plans WHERE id=?", Integer.class, id)).isEqualTo(1000);
    }

    @Test void protectsDefaultPublishedAndIncompleteOffers() throws Exception {
        String token = token(true); UUID id = plan();
        UUID defaultId = UUID.fromString("00000000-0000-0000-0000-000000000001");
        mvc.perform(patch(route(defaultId) + "/status").header("Authorization", token).contentType("application/json").content(state(0, "DISABLED")))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE service_plans SET billing_period_months=NULL WHERE id=?", id);
        mvc.perform(patch(route(id) + "/status").header("Authorization", token).contentType("application/json").content(state(0, "ACTIVE")))
                .andExpect(status().isConflict());
        jdbc.update("UPDATE service_plans SET billing_period_months=1,status='ACTIVE' WHERE id=?", id);
        mvc.perform(put(route(id)).header("Authorization", token).contentType("application/json").content(edit(id, 0)))
                .andExpect(status().isConflict());
    }

    @Test void rejectsUnauthorizedMalformedAndMissingTargets() throws Exception {
        UUID id = plan(); String admin = token(true); String ordinary = token(false);
        mvc.perform(put(route(id)).contentType("application/json").content(edit(id, 0))).andExpect(status().isUnauthorized());
        mvc.perform(put(route(id)).header("Authorization", ordinary).contentType("application/json").content(edit(id, 0))).andExpect(status().isForbidden());
        mvc.perform(patch(route(id) + "/status").header("Authorization", ordinary).contentType("application/json").content(state(0, "ACTIVE"))).andExpect(status().isForbidden());
        mvc.perform(patch(route(id) + "/status").header("Authorization", admin).contentType("application/json").content(state(-1, "ACTIVE"))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(id) + "/status").header("Authorization", admin).contentType("application/json").content(state(0, "BOGUS"))).andExpect(status().isBadRequest());
        mvc.perform(patch(route(UUID.randomUUID()) + "/status").header("Authorization", admin).contentType("application/json").content(state(0, "ACTIVE"))).andExpect(status().isNotFound());
    }
}
