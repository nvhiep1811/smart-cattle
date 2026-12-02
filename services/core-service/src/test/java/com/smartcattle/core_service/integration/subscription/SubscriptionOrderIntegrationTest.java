package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.springframework.transaction.annotation.Propagation;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SubscriptionOrderIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired EntityManager entities;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void simultaneousIdenticalRequestsCommitOneOrder() throws Exception {
        UUID farm = UUID.randomUUID();
        UUID planId = null;
        User user = null;
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            String name = "concurrent_order_" + UUID.randomUUID();
            user = users.saveAndFlush(User.builder().username(name).email(name + "@example.test")
                    .password("unused-test-hash").build());
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Concurrent order farm')", farm);
            jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                    UUID.randomUUID(), farm, user.getId());
            planId = plan();
            Actor owner = new Actor(farm, user.getId(), "Bearer " + tokens.generateToken(user));
            UUID selected = planId;
            String key = UUID.randomUUID().toString();
            var first = executor.submit(() -> {
                ready.countDown();
                if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return prepare(owner, key, selected, "PURCHASE");
            });
            var second = executor.submit(() -> {
                ready.countDown();
                if (!go.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timeout");
                return prepare(owner, key, selected, "PURCHASE");
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        } finally {
            go.countDown();
            executor.shutdown();
            if (!executor.awaitTermination(25, TimeUnit.SECONDS)) {
                executor.shutdownNow();
                assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
            }
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
            if (planId != null) jdbc.update("DELETE FROM service_plans WHERE id=?", planId);
            if (user != null) users.deleteById(user.getId());
        }
    }

    @Test void workersAndSuspendedFarmsCannotPrepareOrders() throws Exception {
        Actor a = actor(); UUID p = plan();
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE user_id=?", a.user()); entities.clear();
        mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "worker")
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE user_id=?", a.user());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", a.farm()); entities.clear();
        mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "suspended")
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isForbidden());
    }

    @Test void schemaOneCannotPrepareNewOrderEvenInOffMode() throws Exception {
        Actor owner = actor(); UUID selected = plan();
        jdbc.update("""
                UPDATE service_plans SET entitlement_policy=
                    '{"schemaVersion":1,"capabilities":["AI_AGENT"],"limits":{"activeCattle":50,"workerSeats":10}}'::jsonb
                WHERE id=?
                """, selected);
        mvc.perform(post(owner.route()).header("Authorization", owner.token()).header("Idempotency-Key", "old-policy")
                .contentType("application/json").content(body(selected, 0, "PURCHASE"))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Long.class, owner.farm())).isZero();
    }

    record Actor(UUID farm, UUID user, String token) {
        String route() { return "/farms/" + farm + "/subscription/orders"; }
    }

    private Actor actor() throws Exception {
        String name = "order_" + UUID.randomUUID().toString().replace("-", "");
        JsonNode data = json.readTree(mvc.perform(post("/test/farms")
                .with(r -> { r.setRemoteAddr(name); return r; }).contentType("application/json")
                .content(json.writeValueAsString(Map.of("username", name, "email", name + "@example.test",
                        "password", "StrongPass!123", "farmName", "Order test farm"))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("data");
        return new Actor(UUID.fromString(data.path("user").path("memberships").get(0).path("farmId").asText()),
                UUID.fromString(data.path("user").path("id").asText()), "Bearer " + data.path("token").asText());
    }

    private UUID plan() {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status,features,limits)
                VALUES (?,?,'Paid offer',250000,'VND',3,'ACTIVE','["REPORTING"]','{"cattle":50}')
                """, id, "ORDER_" + id.toString().replace("-", ""));
        EntitlementTestFixtures.configure(jdbc, id);
        return id;
    }

    private String body(UUID plan, long version, String operation) throws Exception {
        return json.writeValueAsString(Map.of("planId", plan, "expectedPlanVersion", version, "operation", operation));
    }

    private JsonNode prepare(Actor owner, String key, UUID plan, String operation) throws Exception {
        return json.readTree(mvc.perform(post(owner.route()).header("Authorization", owner.token())
                .header("Idempotency-Key", key).contentType("application/json").content(body(plan, 0, operation)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test void snapshotsServerTermsAndReplaysWithoutActivatingSubscription() throws Exception {
        Actor a = actor(); UUID p = plan(); String key = UUID.randomUUID().toString();
        JsonNode first = prepare(a, key, p, "PURCHASE");
        assertThat(first.path("status").asText()).isEqualTo("PREPARED");
        assertThat(first.path("policyState").asText()).isEqualTo("EXPLICIT");
        assertThat(first.at("/policySnapshot/planId").asText()).isEqualTo(p.toString());
        assertThat(first.at("/policySnapshot/policyRevision").asLong()).isEqualTo(1L);
        assertThat(first.at("/policySnapshot/policy/limits/activeCattle").asLong()).isEqualTo(50L);
        assertThat(first.path("offer").path("price").decimalValue()).isEqualByComparingTo("250000");
        assertThat(first.path("offer").path("billingPeriodMonths").asInt()).isEqualTo(3);
        assertThat(first.path("offer").path("limits").path("cattle").asInt()).isEqualTo(50);
        UUID orderId = UUID.fromString(first.path("id").asText());
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_origin FROM subscription_orders WHERE id=?",
                String.class, orderId)).isEqualTo("EXPLICIT");
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_revision FROM subscription_orders WHERE id=?",
                Long.class, orderId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_snapshot->'limits'->>'activeCattle' FROM subscription_orders WHERE id=?",
                String.class, orderId)).isEqualTo("50");
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE id=?", p);
        jdbc.update("UPDATE service_plans SET name='Changed',price=900000,status='DISABLED',version=version+1 WHERE id=?", p);
        assertThat(prepare(a, key, p, "PURCHASE")).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_revision FROM subscription_orders WHERE id=?",
                Long.class, orderId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject("SELECT entitlement_policy_snapshot->'limits'->>'activeCattle' FROM subscription_orders WHERE id=?",
                String.class, orderId)).isEqualTo("50");
        JsonNode fetched = json.readTree(mvc.perform(get(a.route() + "/" + first.path("id").asText())
                .header("Authorization", a.token())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        assertThat(fetched).isEqualTo(first);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, a.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT service_plan_id::text FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", String.class, a.farm()))
                .isEqualTo("00000000-0000-0000-0000-000000000001");
    }

    @Test void newCheckoutRejectsUnconfiguredPolicyWithoutCreatingAnOrderEvenWhenEnforcementIsOff() throws Exception {
        Actor a = actor(); UUID p = plan();
        jdbc.update("UPDATE service_plans SET entitlement_policy=NULL,entitlement_policy_revision=0 WHERE id=?", p);
        mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "no-policy")
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, a.farm()))
                .isZero();
    }

    @Test void unconfiguredHistoricalOrderDoesNotInventAPurchasedPolicy() throws Exception {
        Actor a = actor(); UUID p = plan();
        JsonNode order = prepare(a, "historical", p, "PURCHASE");
        UUID id = UUID.fromString(order.path("id").asText());
        jdbc.update("""
                UPDATE subscription_orders SET status='EXPIRED',entitlement_policy_origin='UNCONFIGURED',
                    entitlement_policy_snapshot=NULL,entitlement_policy_revision=NULL WHERE id=?
                """, id);
        JsonNode read = json.readTree(mvc.perform(get(a.route() + "/" + id).header("Authorization", a.token()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(read.path("policyState").asText()).isEqualTo("UNCONFIGURED");
        assertThat(read.path("policySnapshot").isNull()).isTrue();
        assertThat(read.path("status").asText()).isEqualTo("EXPIRED");
    }

    @Test void rejectsChangedPayloadAndSecondUnresolvedOrder() throws Exception {
        Actor a = actor(); UUID p = plan(); UUID other = plan(); String key = UUID.randomUUID().toString();
        prepare(a, key, p, "PURCHASE");
        JsonNode sameKeyConflict = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", key)
                .contentType("application/json").content(body(other, 0, "PURCHASE"))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString());
        assertThat(sameKeyConflict.path("code").asText()).isEqualTo("CONFLICT");
        JsonNode secondOrderConflict = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType("application/json").content(body(other, 0, "PURCHASE"))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString());
        assertThat(secondOrderConflict.path("code").asText()).isEqualTo("SUBSCRIPTION_ORDER_ALREADY_OPEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, a.farm())).isEqualTo(1);
    }

    @Test void rejectsStaleDisabledFreeAndInvalidRequests() throws Exception {
        Actor a = actor(); UUID p = plan();
        JsonNode stale = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "stale")
                .contentType("application/json").content(body(p, 1, "PURCHASE"))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString());
        assertThat(stale.path("code").asText()).isEqualTo("SERVICE_PLAN_VERSION_MISMATCH");
        jdbc.update("UPDATE service_plans SET status='DISABLED' WHERE id=?", p);
        JsonNode disabled = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "disabled")
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString());
        assertThat(disabled.path("code").asText()).isEqualTo("SERVICE_PLAN_NOT_PURCHASABLE");
        JsonNode free = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "free")
                .contentType("application/json").content(body(UUID.fromString("00000000-0000-0000-0000-000000000001"), 0, "PURCHASE")))
                .andExpect(status().isConflict()).andReturn().getResponse().getContentAsString());
        assertThat(free.path("code").asText()).isEqualTo("SERVICE_PLAN_NOT_PURCHASABLE");
        mvc.perform(post(a.route()).header("Authorization", a.token()).contentType("application/json")
                .content(body(p, 0, "PURCHASE"))).andExpect(status().isBadRequest());
        mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "invalid")
                .contentType("application/json").content("{\"operation\":\"PURCHASE\"}")).andExpect(status().isBadRequest());
    }

    @Test void authorizationAppliesToCreationReadAndReplay() throws Exception {
        Actor a = actor(); Actor b = actor(); UUID p = plan(); String key = UUID.randomUUID().toString();
        JsonNode order = prepare(a, key, p, "PURCHASE");
        String route = a.route() + "/" + order.path("id").asText();
        mvc.perform(get(route)).andExpect(status().isUnauthorized());
        mvc.perform(get(route).header("Authorization", b.token())).andExpect(status().isForbidden());
        mvc.perform(get(b.route() + "/" + order.path("id").asText()).header("Authorization", b.token())).andExpect(status().isNotFound());
        mvc.perform(post(a.route()).header("Authorization", b.token()).header("Idempotency-Key", key)
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isForbidden());
        mvc.perform(get(route).header("Authorization", a.token()).header("X-Farm-Id", b.farm())).andExpect(status().isBadRequest());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE user_id=?", a.user()); entities.clear();
        mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", key)
                .contentType("application/json").content(body(p, 0, "PURCHASE"))).andExpect(status().isForbidden());
    }

    @Test void renewalAndChangeBindExistingExpiry() throws Exception {
        Actor a = actor(); UUID p = plan(); UUID other = plan();
        Instant nearExpiry = Instant.now().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update("UPDATE farm_subscriptions SET service_plan_id=?,expires_at=? WHERE farm_id=?", p, Timestamp.from(nearExpiry), a.farm());
        JsonNode wrongOp = json.readTree(mvc.perform(post(a.route()).header("Authorization", a.token()).header("Idempotency-Key", "wrong-operation")
                .contentType("application/json").content(body(other, 0, "PURCHASE"))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString());
        assertThat(wrongOp.path("code").asText()).isEqualTo("SUBSCRIPTION_STATE_CHANGED");
        JsonNode renewal = prepare(a, "renewal", p, "RENEW");
        assertThat(Instant.parse(renewal.path("basisExpiresAt").asText())).isEqualTo(nearExpiry);
        jdbc.update("UPDATE subscription_orders SET created_at='2020-01-01Z',expires_at='2020-01-02Z' WHERE farm_id=?", a.farm());
        JsonNode change = prepare(a, "change", other, "CHANGE");
        assertThat(Instant.parse(change.path("basisExpiresAt").asText())).isEqualTo(nearExpiry);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class,
                UUID.fromString(renewal.path("id").asText()))).isEqualTo("EXPIRED");
        JsonNode replay = prepare(a, "renewal", p, "RENEW");
        assertThat(replay.path("id").asText()).isEqualTo(renewal.path("id").asText());
        assertThat(replay.path("status").asText()).isEqualTo("EXPIRED");
    }
}
