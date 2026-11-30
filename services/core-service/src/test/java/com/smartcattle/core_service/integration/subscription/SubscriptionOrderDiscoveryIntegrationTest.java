package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.integration.payment.PayOsPaymentEvidence;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import jakarta.persistence.EntityManager;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SubscriptionOrderDiscoveryIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired EntityManager entities;
    @Autowired ProviderFixture provider;
    @Autowired PaymentSettlementService settlements;

    @TestConfiguration(proxyBeanMethods = false)
    static class ProviderFixture {
        final AtomicInteger creates = new AtomicInteger();
        final AtomicInteger lookups = new AtomicInteger();

        private PaymentGatewayRegistry registry() {
            return PaymentGatewayTestFixtures.registry("discovery-test", request -> {
                creates.incrementAndGet();
                return new PaymentLink(request.orderCode(), request.amount(), "private-link-id",
                        URI.create("https://pay.payos.vn/web/discovery-test"), "private-qr");
            }, (code, amount) -> {
                lookups.incrementAndGet();
                return new Observation(code, amount, "private-link-id", "PENDING", 0, amount);
            });
        }

        @Bean PaymentDispatchCoordinator discoveryDispatch(PaymentDispatchService ledger) {
            return new PaymentDispatchCoordinator(ledger, registry(),
                    URI.create("https://example.test/cancel"), URI.create("https://example.test/return"));
        }

        @Bean PaymentReconciliationCoordinator discoveryReconcile(PaymentDispatchService ledger) {
            return new PaymentReconciliationCoordinator(ledger, registry());
        }
    }

    @Test void discoversPendingOrderWithoutKeyAndResumesExistingCheckoutAndReconcile() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID id = prepare(owner);
        int creates = provider.creates.get(), lookups = provider.lookups.get();
        JsonNode initial = data(command(owner, id, "checkout").andExpect(status().isOk()));
        assertThat(initial.path("status").asString()).isEqualTo("PENDING");
        var before = jdbc.queryForMap("SELECT * FROM subscription_orders WHERE id=?", id);
        JsonNode page = data(list(owner, "").andExpect(status().isOk()));
        assertThat(page.at("/page/totalElements").asLong()).isEqualTo(1);
        JsonNode found = page.path("items").get(0);
        assertThat(found.path("id").asString()).isEqualTo(id.toString());
        assertThat(found.path("status").asString()).isEqualTo("PENDING");
        assertThat(found.propertyNames()).containsExactlyInAnyOrder("id", "farmId", "planVersion", "operation",
                "offer", "basisSubscriptionId", "basisExpiresAt", "status", "createdAt", "expiresAt",
                "policyState", "policySnapshot", "checkoutResolvedAt", "settlementAppliedAt", "settlementStatus");
        assertThat(found.path("settlementStatus").isNull()).isTrue();
        assertThat(found.path("settlementAppliedAt").isNull()).isTrue();
        assertThat(page.toString()).doesNotContain("private-link-id", "private-qr", "providerRequest",
                "providerObservation", "dispatchToken", "idempotencyKey", "actorId", "checkoutUrl");
        assertThat(jdbc.queryForMap("SELECT * FROM subscription_orders WHERE id=?", id)).isEqualTo(before);
        assertThat(provider.creates.get()).isEqualTo(creates + 1);
        assertThat(provider.lookups.get()).isEqualTo(lookups);
        assertThat(data(mvc.perform(get(route(owner) + "/" + id).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()))).isEqualTo(found);
        assertThat(data(command(owner, id, "checkout").andExpect(status().isOk()))).isEqualTo(initial);
        assertThat(provider.creates.get()).isEqualTo(creates + 1);
        JsonNode reconciled = data(command(owner, id, "reconcile").andExpect(status().isOk()));
        assertThat(reconciled.path("orderId").asString()).isEqualTo(id.toString());
        assertThat(reconciled.path("providerStatus").asString()).isEqualTo("PENDING");
        assertThat(provider.lookups.get()).isEqualTo(lookups + 1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?",
                Integer.class, owner.farm())).isEqualTo(1);
    }

    @Test void reflectsVerifiedAndAppliedSettlementInOrderAndCheckoutReadsWithoutProviderLookup() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID id = prepare(owner);
        command(owner, id, "checkout").andExpect(status().isOk());
        long orderCode = jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?",
                Long.class, id);
        int lookupsBefore = provider.lookups.get();

        var accepted = settlements.accept("discovery-test",
                PayOsPaymentEvidence.recovered(new Observation(orderCode, 10000L, "private-link-id",
                        "PAID", 10000L, 0L, "bank-ref-discovery-1")));
        assertThat(accepted.state()).isEqualTo("VERIFIED");

        JsonNode pendingApplyOrder = data(mvc.perform(get(route(owner) + "/" + id).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()));
        assertThat(pendingApplyOrder.path("settlementStatus").asString()).isEqualTo("VERIFIED_PENDING_APPLY");
        assertThat(pendingApplyOrder.path("settlementAppliedAt").isNull()).isTrue();

        JsonNode pendingApplyCheckout = data(command(owner, id, "checkout").andExpect(status().isOk()));
        assertThat(pendingApplyCheckout.path("settlementStatus").asString()).isEqualTo("VERIFIED_PENDING_APPLY");
        assertThat(pendingApplyCheckout.path("settlementAppliedAt").isNull()).isTrue();

        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");

        JsonNode appliedOrder = data(mvc.perform(get(route(owner) + "/" + id).header("Authorization", owner.bearer()))
                .andExpect(status().isOk()));
        assertThat(appliedOrder.path("settlementStatus").asString()).isEqualTo("APPLIED");
        assertThat(appliedOrder.path("settlementAppliedAt").isNull()).isFalse();

        JsonNode appliedCheckout = data(command(owner, id, "checkout").andExpect(status().isOk()));
        assertThat(appliedCheckout.path("settlementStatus").asString()).isEqualTo("APPLIED");
        assertThat(appliedCheckout.path("settlementAppliedAt").isNull()).isFalse();
        assertThat(provider.lookups.get()).isEqualTo(lookupsBefore);
    }

    @Test void paginatesAllHistoryWithStableTiesAndMapsExpiryWithoutWriting() throws Exception {
        Actor owner = actor("FARM_OWNER");
        UUID lower = UUID.fromString("10000000-0000-0000-0000-000000000001");
        UUID higher = UUID.fromString("f0000000-0000-0000-0000-000000000002");
        UUID old = prepare(owner);
        jdbc.update("UPDATE subscription_orders SET id=?,status='EXPIRED',created_at='2000-01-01Z',expires_at='2000-01-02Z' WHERE id=?",
                lower, old);
        UUID recent = prepare(owner);
        jdbc.update("UPDATE subscription_orders SET id=?,created_at='2000-01-01Z',expires_at='2000-01-02Z' WHERE id=?",
                higher, recent);
        Actor otherFarm = additional(owner, "ACTIVE", "ACTIVE");
        prepare(otherFarm);
        JsonNode first = data(list(owner, "?size=1").andExpect(status().isOk()));
        JsonNode second = data(list(owner, "?page=1&size=1").andExpect(status().isOk()));
        assertThat(first.at("/items/0/id").asString()).isEqualTo(higher.toString());
        assertThat(second.at("/items/0/id").asString()).isEqualTo(lower.toString());
        assertThat(first.at("/items/0/status").asString()).isEqualTo("EXPIRED");
        assertThat(first.at("/page/totalElements").asLong()).isEqualTo(2);
        assertThat(first.at("/page/totalPages").asLong()).isEqualTo(2);
        assertThat(second.at("/page/page").asInt()).isEqualTo(1);
        assertThat(data(list(owner, "?page=2&size=1").andExpect(status().isOk())).path("items").size()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, higher))
                .isEqualTo("PREPARED");
    }

    @Test void enforcesOwnerCurrentMembershipFarmAndSelector() throws Exception {
        Actor owner = actor("FARM_OWNER"), stranger = actor("FARM_OWNER"), worker = actor("FIELD_WORKER");
        mvc.perform(get(route(owner))).andExpect(status().isUnauthorized());
        mvc.perform(get(route(owner)).header("Authorization", stranger.bearer())).andExpect(status().isForbidden());
        list(worker, "").andExpect(status().isForbidden());
        mvc.perform(get(route(owner)).header("Authorization", owner.bearer()).header("X-Farm-Id", stranger.farm()))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE id=?", owner.membership());
        entities.clear();
        list(owner, "").andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE' WHERE id=?", owner.membership());
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", owner.farm());
        entities.clear();
        list(owner, "").andExpect(status().isForbidden());
    }

    @Test void validatesPageBoundsAndReturnsStandardEmptyPage() throws Exception {
        Actor owner = actor("FARM_OWNER");
        for (String query : List.of("?page=-1", "?size=0", "?size=51", "?page=invalid", "?size=invalid")) {
            list(owner, query).andExpect(status().isBadRequest());
        }
        JsonNode empty = data(list(owner, "").andExpect(status().isOk()));
        assertThat(empty.path("items").size()).isZero();
        assertThat(empty.at("/page/page").asInt()).isZero();
        assertThat(empty.at("/page/size").asInt()).isEqualTo(20);
        assertThat(empty.at("/page/totalElements").asLong()).isZero();
        assertThat(empty.at("/page/totalPages").asLong()).isZero();
    }

    private UUID prepare(Actor owner) throws Exception {
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Discovery offer',10000,'VND',1,'ACTIVE')
                """, plan, "DISCOVERY_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        return UUID.fromString(data(mvc.perform(post(route(owner)).header("Authorization", owner.bearer())
                .header("Idempotency-Key", UUID.randomUUID().toString()).contentType("application/json")
                .content(json.writeValueAsString(Map.of("planId", plan, "expectedPlanVersion", 0, "operation", "PURCHASE"))))
                .andExpect(status().isOk())).path("id").asString());
    }

    private String route(Actor actor) { return "/farms/" + actor.farm() + "/subscription/orders"; }
    private ResultActions list(Actor actor, String query) throws Exception {
        return mvc.perform(get(route(actor) + query).header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()));
    }
    private ResultActions command(Actor actor, UUID id, String operation) throws Exception {
        return mvc.perform(post(route(actor) + "/" + id + "/" + operation).header("Authorization", actor.bearer()));
    }
}
