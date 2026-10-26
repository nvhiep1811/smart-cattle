package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture;
import com.smartcattle.core_service.testsupport.farm.MultiFarmTestFixture.Actor;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.gateway.PaymentGatewayRegistry;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentReconciliationCoordinator;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentChannelRoutingIntegrationTest extends MultiFarmTestFixture {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired PaymentDispatchService ledger;
    @Autowired SubscriptionOrderService orders;

    @Test void disabledProviderKeepsCheckoutAndReconcileUnavailableWithoutAllocatingAnIntent() throws Exception {
        Actor actor = actor("FARM_OWNER");
        UUID order = UUID.randomUUID();
        for (String operation : List.of("checkout", "reconcile")) {
            mvc.perform(post("/farms/{farmId}/subscription/orders/{orderId}/{operation}", actor.farm(), order, operation)
                    .header("Authorization", actor.bearer()).header("X-Farm-Id", actor.farm()))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?",
                Integer.class, actor.farm())).isZero();
    }

    @Test void changedMerchantConfigurationCannotReconcileAnExistingIntentThroughTheNewMerchant() {
        checkStoredMerchant(false);
    }

    @Test void registeredStoredMerchantIsUsedInsteadOfTheNewCheckoutDefault() {
        checkStoredMerchant(true);
    }

    private void checkStoredMerchant(boolean oldMerchantAvailable) {
        Actor actor = actor("FARM_OWNER");
        UUID plan = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Fixture',10000,'VND',1,'ACTIVE')
                """, plan, "BOUNDARY_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        var attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                users.findById(actor.user()).orElseThrow(), null, List.of()));
        try {
            UUID order = orders.prepare(actor.farm(), UUID.randomUUID().toString(),
                    new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
            var intent = ledger.begin(actor.farm(), order, "old-merchant", URI.create("https://app.example/cancel"),
                    URI.create("https://app.example/return"));
            AtomicInteger wrongMerchantCalls = new AtomicInteger();
            BiFunction<Long, Long, Observation> newMerchant = (code, amount) -> {
                wrongMerchantCalls.incrementAndGet();
                return new Observation(code, amount, "wrong-link", "PENDING", 0, amount);
            };
            var current = PaymentGatewayTestFixtures.querying("new-merchant", newMerchant).checkout();
            AtomicInteger oldMerchantCalls = new AtomicInteger();
            var previous = PaymentGatewayTestFixtures.querying("old-merchant", (code, amount) -> {
                oldMerchantCalls.incrementAndGet();
                return new Observation(code, amount, "old-link", "PENDING", 0, amount);
            }).checkout();
            var registry = new PaymentGatewayRegistry(oldMerchantAvailable ? List.of(current, previous) : List.of(current),
                    "new-merchant");
            var coordinator = new PaymentReconciliationCoordinator(ledger, registry);
            if (oldMerchantAvailable) {
                var observed = coordinator.reconcile(actor.farm(), order);
                assertThat(observed.channel()).isEqualTo("old-merchant");
                assertThat(observed.observation().paymentLinkId()).isEqualTo("old-link");
                assertThat(oldMerchantCalls).hasValue(1);
            } else {
                assertThatThrownBy(() -> coordinator.reconcile(actor.farm(), order))
                        .isInstanceOfSatisfying(AppException.class,
                                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
                assertThat(oldMerchantCalls).hasValue(0);
            }
            assertThat(wrongMerchantCalls).hasValue(0);
            assertThat(jdbc.queryForObject("SELECT dispatch_token FROM subscription_orders WHERE id=?", UUID.class, order))
                    .isEqualTo(intent.token());
            assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order))
                    .isEqualTo("CREATING");
        } finally {
            SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); attributes.requestCompleted();
        }
    }
}
