package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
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
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PendingFarmSettlementIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    private UUID farm;
    private UUID plan;
    private ServletRequestAttributes request;
    private User owner;
    private Ticket lateDispatch;
    private PaymentLink lateLink;

    @BeforeEach void fixture() {
        String username = "pending_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(username).email(username + "@example.test").password("test-only").build());
        farm = UUID.randomUUID(); plan = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name,status) VALUES (?,'Pending payment fixture','ACTIVE')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        OwnerPlanPaymentFixture.plan(jdbc, plan, "PENDING_" + plan, "Fixture paid plan", 10000);
        request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    @AfterEach void clearThreadContext() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void paidCallbackBeforeLinkCompletionDoesNotDoubleGrant() {
        UUID event = paidEvent(true);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        dispatch.complete(lateDispatch, lateLink);
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(terms()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WORKER", "FOREIGN", "DISABLED_MEMBERSHIP", "DISABLED_USER", "STALE_TOKEN"})
    void pendingBillingCannotBypassOwnerOrCurrentAccountAuthorization(String kind) {
        switch (kind) {
            case "WORKER" -> jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=?", farm);
            case "FOREIGN" -> {
                String name = "foreign_" + UUID.randomUUID();
                User other = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("test-only").build());
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(other, null, List.of()));
            }
            case "DISABLED_MEMBERSHIP" -> jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=?", farm);
            case "DISABLED_USER" -> jdbc.update("UPDATE users SET enabled=false WHERE id=?", owner.getId());
            case "STALE_TOKEN" -> jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", owner.getId());
            default -> throw new IllegalArgumentException(kind);
        }
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50)))
                .isInstanceOfSatisfying(AppException.class, failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "CLOSED"})
    void stoppedFarmKeepsPaymentEvidenceWithoutStartingPaidTerm(String stoppedState) {
        UUID event = paidEvent(false);
        jdbc.update("UPDATE farms SET status=? WHERE id=?", stoppedState, farm);
        assertThat(settlements.apply(event).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(settlements.apply(event).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(state()).isEqualTo(stoppedState);
        assertThat(terms()).isZero();
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE id=?", String.class, event)).isEqualTo("VERIFIED");
    }

    @Test void failedFinalizationRollsBackActivationAndRemainsRetryable() {
        UUID event = paidEvent(false);
        String constraint = "fixture_finalization_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("ALTER TABLE subscription_payment_settlements ADD CONSTRAINT " + constraint
                + " CHECK (payment_event_id<>'" + event + "'::uuid OR status<>'APPLIED') NOT VALID");
        try {
            assertThatThrownBy(() -> settlements.apply(event)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(state()).isEqualTo("ACTIVE");
            assertThat(terms()).isZero();
            assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE payment_event_id=?",
                    String.class, event)).isEqualTo("VERIFIED_PENDING_APPLY");
        } finally {
            jdbc.execute("ALTER TABLE subscription_payment_settlements DROP CONSTRAINT " + constraint);
        }
        assertThat(settlements.apply(event).state()).isEqualTo("APPLIED");
        assertThat(state()).isEqualTo("ACTIVE");
        assertThat(terms()).isEqualTo(1);
    }

    @Test void stoppedFarmCannotPrepareNewCheckout() {
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        assertThatThrownBy(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50))).isInstanceOf(AppException.class);
    }

    private UUID paidEvent(boolean beforeLinkCompletion) {
        UUID order = assertDoesNotThrow(() -> orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE, 50)).id());
        var ticket = dispatch.begin(farm, order, "onboarding-test", URI.create("https://app.example.test/cancel"),
                URI.create("https://app.example.test/return"));
        String reference = "fixture-" + UUID.randomUUID();
        var link = new PaymentLink(ticket.request().orderCode(), 10000, reference,
                URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr");
        lateDispatch = ticket; lateLink = link;
        if (!beforeLinkCompletion) dispatch.complete(ticket, link);
        var event = new VerifiedPaymentEvent(ticket.request().orderCode(), 10000, "VND", reference,
                reference, "00", true, "2026-11-08 00:00:00", "fixture-hash-" + reference);
        var accepted = settlements.accept("onboarding-test", event);
        assertThat(settlements.accept("onboarding-test", event).eventId()).isEqualTo(accepted.eventId());
        return accepted.eventId();
    }

    private String state() { return jdbc.queryForObject("SELECT status FROM farms WHERE id=?", String.class, farm); }
    private int terms() {
        return jdbc.queryForObject("SELECT count(*) FROM owner_plan_terms WHERE owner_user_id=? AND source_order_id IS NOT NULL",
                Integer.class, owner.getId());
    }
}
