package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Claim;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real transaction/HTTP financial lifecycle; only incoming provider evidence is synthetic. */
@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaymentEventResolutionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired PaymentRecoveryService recovery;
    @Autowired MockMvc mvc;
    private UUID farm, plan, order;
    private User owner, admin;
    private long orderCode;
    private String clientIp;
    private ServletRequestAttributes attributes;

    @BeforeEach void fixture() {
        owner = users.saveAndFlush(User.builder().username("fund_owner_" + UUID.randomUUID()).password("fixture-only").build());
        admin = users.saveAndFlush(User.builder().username("fund_admin_" + UUID.randomUUID()).password("fixture-only")
                .platformRole(PlatformRole.SUPER_ADMIN).build());
        farm = UUID.randomUUID(); plan = UUID.randomUUID();
        clientIp = "2001:db8:" + farm.toString().replace("-", "").substring(0, 24).replaceAll("(.{4})(?!$)", "$1:");
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Financial resolution fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) "
                + "SELECT ?,?,id,'ACTIVE',now() FROM service_plans WHERE is_default=true", UUID.randomUUID(), farm);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) "
                + "VALUES (?,?,'Financial resolution plan',10000,'VND',1,'ACTIVE')", plan, "FUNDS_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        order = orders.prepare(farm, UUID.randomUUID().toString(),
                new PrepareSubscriptionOrderRequest(plan, 0L, Operation.PURCHASE)).id();
        var ticket = dispatch.begin(farm, order, "funds-fixture", URI.create("https://example.test/cancel"), URI.create("https://example.test/return"));
        orderCode = ticket.request().orderCode();
        dispatch.complete(ticket, new PaymentLink(orderCode, 10000, "funds-" + order,
                URI.create("https://example.test/pay"), "fixture-qr"));
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @AfterEach void clear() {
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
        attributes.requestCompleted();
    }

    @Test void operatorAppliesRestoredOrdinaryPaymentOnceAndReplaysItsAuditReceipt() throws Exception {
        var paid = park();
        jdbc.update("UPDATE farms SET status='ACTIVE' WHERE id=?", farm);
        String key = UUID.randomUUID().toString();
        String first = command(paid.eventId(), key, "APPLY", 0, "review-" + order)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("APPLIED"))
                .andExpect(jsonPath("$.data.version").value(1)).andReturn().getResponse().getContentAsString();
        String replay = command(paid.eventId(), key, "APPLY", 0, "review-" + order)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(replay).isEqualTo(first);
        assertThat(settlementState(paid)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_event_resolution_actions WHERE payment_event_id=?",
                Integer.class, paid.eventId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?",
                Integer.class, order)).isEqualTo(1);
    }

    @Test void refundApprovalFencesRecoveryAndOnlyRecordedEvidenceClosesOrdinaryOrder() throws Exception {
        var paid = fund(10000, "bank-original-" + order);
        Claim old = recovery.claim(new Candidate(Kind.SETTLEMENT, farm, order, paid.eventId())).orElseThrow();
        jdbc.update("UPDATE farms SET status='CLOSED' WHERE id=?", farm);
        command(paid.eventId(), "approve", "APPROVE_REFUND", 0, "review-" + order)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("REFUND_APPROVED"));
        assertThat(recovery.settle(old)).isFalse();
        assertThat(jdbc.queryForObject("SELECT settlement_applied_at IS NULL FROM subscription_orders WHERE id=?",
                Boolean.class, order)).isTrue();
        command(paid.eventId(), "apply-after-approval", "APPLY", 1, "review-other-" + order).andExpect(status().isConflict());
        command(paid.eventId(), "record", "RECORD_REFUND", 1, "outbound-" + order)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.state").value("REFUND_RECORDED"));
        assertThat(settlementState(paid)).isEqualTo("RESOLVED_WITHOUT_APPLICATION");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PAYMENT_RESOLVED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?", Integer.class, order)).isZero();
        command(paid.eventId(), "record", "RECORD_REFUND", 1, "outbound-" + order).andExpect(status().isOk());
    }

    @Test void additionalMoneyRefundNeverTouchesTheFirstAppliedPayment() throws Exception {
        var first = fund(10000, "bank-first-" + order);
        settlements.apply(first.eventId());
        var extra = fund(10000, "bank-extra-" + order);
        assertThat(extra.state()).isEqualTo("REQUIRES_RECONCILIATION");
        command(extra.eventId(), "cannot-allocate", "APPLY", 0, "review-extra-" + order).andExpect(status().isConflict());
        command(extra.eventId(), "approve-extra", "APPROVE_REFUND", 0, "review-extra-" + order).andExpect(status().isOk());
        command(extra.eventId(), "record-extra", "RECORD_REFUND", 1, "extra-outbound-" + order).andExpect(status().isOk());
        assertThat(settlementState(first)).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_events WHERE id=?", String.class, first.eventId())).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE source_order_id=?", Integer.class, order)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT amount FROM subscription_payment_events WHERE id=?", Long.class, extra.eventId())).isEqualTo(10000L);
    }

    @Test void partialTransfersAreRefundedIndividuallyAndNeverAggregatedIntoFakeEvidence() throws Exception {
        var a = fund(4000, "bank-A-" + order);
        var b = fund(6000, "bank-B-" + order);
        assertThat(a.state()).isEqualTo("REJECTED");
        assertThat(b.state()).isEqualTo("REJECTED");
        jdbc.update("UPDATE subscription_orders SET dispatched_at=now()-interval '10 minutes' WHERE id=?", order);
        var lookup = recovery.claim(new Candidate(Kind.RECONCILIATION, farm, order, null)).orElseThrow();
        recovery.observed(lookup, new Observation(orderCode, 10000, "funds-" + order, "PAID", 10000, 0, null), null);
        command(a.eventId(), "approve-A", "APPROVE_REFUND", 0, "review-A-" + order).andExpect(status().isOk());
        command(a.eventId(), "record-A", "RECORD_REFUND", 1, "outbound-A-" + order)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.amountVnd").value(4000));
        command(b.eventId(), "approve-B", "APPROVE_REFUND", 0, "review-B-" + order).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT checkout_resolved_at IS NULL FROM subscription_orders WHERE id=?", Boolean.class, order)).isTrue();
        command(b.eventId(), "record-B", "RECORD_REFUND", 1, "outbound-B-" + order)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.amountVnd").value(6000));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE subscription_order_id=?", Integer.class, order)).isZero();
        assertThat(jdbc.queryForObject("SELECT amount FROM subscription_payment_events WHERE id=?", Long.class, a.eventId())).isEqualTo(4000L);
        assertThat(jdbc.queryForObject("SELECT amount FROM subscription_payment_events WHERE id=?", Long.class, b.eventId())).isEqualTo(6000L);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order)).isEqualTo("PAYMENT_RESOLVED");
        var late = fund(10000, "late-after-refund-" + order);
        assertThat(late.state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_settlements WHERE subscription_order_id=?", Integer.class, order)).isZero();
    }

    @Test void sameOutboundTransferCannotRefundTwoEvents() throws Exception {
        var a = fund(4000, "unique-A-" + order);
        var b = fund(6000, "unique-B-" + order);
        command(a.eventId(), "approve-A", "APPROVE_REFUND", 0, "review-A-" + order).andExpect(status().isOk());
        command(b.eventId(), "approve-B", "APPROVE_REFUND", 0, "review-B-" + order).andExpect(status().isOk());
        String reference = "outbound-shared-" + order;
        command(a.eventId(), "record-A", "RECORD_REFUND", 1, reference).andExpect(status().isOk());
        command(b.eventId(), "record-B", "RECORD_REFUND", 1, reference.toUpperCase()).andExpect(status().isConflict());
    }

    @Test void appliedMoneyCannotBeRefundedAndScopeCannotBeSubstituted() throws Exception {
        var paid = fund(10000, "applied-" + order);
        settlements.apply(paid.eventId());
        command(paid.eventId(), "bad-refund", "APPROVE_REFUND", 0, "review-" + order).andExpect(status().isConflict());
        mvc.perform(post(path(UUID.randomUUID(), order, paid.eventId())).with(request -> { request.setRemoteAddr(clientIp); return request; })
                .header("Authorization", "Bearer " + tokens.generateToken(admin)).header("Idempotency-Key", "wrong-scope")
                .contentType("application/json").content(body("APPROVE_REFUND", 0, "review-" + order)))
                .andExpect(status().isConflict());
        assertThat(settlementState(paid)).isEqualTo("APPLIED");
    }

    @Test void ownerCannotPerformOperatorDecisionAndDisabledOperatorCannotReplay() throws Exception {
        var paid = park();
        mvc.perform(post(path(farm, order, paid.eventId())).with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", "Bearer " + tokens.generateToken(owner))
                .header("Idempotency-Key", "owner-forbidden").contentType("application/json")
                .content(body("APPROVE_REFUND", 0, "review-" + order))).andExpect(status().isForbidden());
        command(paid.eventId(), "approved", "APPROVE_REFUND", 0, "review-" + order).andExpect(status().isOk());
        jdbc.update("UPDATE users SET enabled=false WHERE id=?", admin.getId());
        mvc.perform(post(path(farm, order, paid.eventId())).with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", "Bearer " + tokens.generateToken(admin))
                .header("Idempotency-Key", "approved").contentType("application/json")
                .content(body("APPROVE_REFUND", 0, "review-" + order))).andExpect(status().isUnauthorized());
    }

    @Test void concurrentApplicationAndRefundApprovalCannotAllocateTheSameFundsTwice() throws Exception {
        var paid = fund(10000, "racing-" + order);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var application = executor.submit(() -> command(paid.eventId(), "racing-apply", "APPLY", 0, "review-apply-" + order)
                    .andReturn().getResponse().getStatus());
            var refund = executor.submit(() -> command(paid.eventId(), "racing-refund", "APPROVE_REFUND", 0, "review-refund-" + order)
                    .andReturn().getResponse().getStatus());
            assertThat(List.of(application.get(15, TimeUnit.SECONDS), refund.get(15, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_event_resolution_actions WHERE payment_event_id=?",
                Integer.class, paid.eventId())).isEqualTo(1);
        String outcome = jdbc.queryForObject("SELECT state FROM subscription_payment_event_resolution_actions WHERE payment_event_id=?",
                String.class, paid.eventId());
        assertThat(settlementState(paid)).isEqualTo("APPLIED".equals(outcome) ? "APPLIED" : "REQUIRES_RECONCILIATION");
    }

    @Test void changedSourceAndStaleVersionCannotRecordRefundOrRewriteItsImmutableApproval() throws Exception {
        var paid = park();
        command(paid.eventId(), "approval", "APPROVE_REFUND", 0, "review-" + order).andExpect(status().isOk());
        command(paid.eventId(), "stale-record", "RECORD_REFUND", 0, "outbound-" + order).andExpect(status().isConflict());
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_payment_event_resolution_actions SET reason='rewritten' WHERE payment_event_id=?", paid.eventId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("immutable");
        jdbc.update("UPDATE subscription_orders SET offer=jsonb_set(offer,'{billingPeriodMonths}','2'::jsonb) WHERE id=?", order);
        command(paid.eventId(), "changed-record", "RECORD_REFUND", 1, "outbound-" + order).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_refund_evidence WHERE payment_event_id=?", Integer.class, paid.eventId())).isZero();
    }

    @Test void operatorQueueFindsPartialTransfersAndRemovesOnlyCompletedEvent() throws Exception {
        var a = fund(4000, "queue-A-" + order);
        var b = fund(6000, "queue-B-" + order);
        mvc.perform(get("/admin/payments/event-resolutions").with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[?(@.eventId == '" + a.eventId() + "')]").isNotEmpty());
        command(a.eventId(), "queue-approve", "APPROVE_REFUND", 0, "review-" + order).andExpect(status().isOk());
        command(a.eventId(), "queue-record", "RECORD_REFUND", 1, "outbound-" + order).andExpect(status().isOk());
        mvc.perform(get("/admin/payments/event-resolutions").with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", "Bearer " + tokens.generateToken(admin)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[?(@.eventId == '" + a.eventId() + "')]").isEmpty())
                .andExpect(jsonPath("$.data[?(@.eventId == '" + b.eventId() + "')]").isNotEmpty());
    }

    @Test void ownerHistoryShowsApprovalWithoutMoneyOutAndOnlyRecordedPartialRefundAsMoneyOut() throws Exception {
        var partial = fund(4000, "incoming-private-" + order);
        command(partial.eventId(), "history-approve", "APPROVE_REFUND", 0, "private-review-" + order).andExpect(status().isOk());
        String ownerToken = "Bearer " + tokens.generateToken(owner);
        String history = "/farms/" + farm + "/subscription/payments";
        mvc.perform(get(history).with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", ownerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].kind").value("PROVIDER_PAYMENT"))
                .andExpect(jsonPath("$.data.items[0].resolutionState").value("REFUND_APPROVED"));
        mvc.perform(get(history).with(request -> { request.setRemoteAddr(clientIp); return request; }).param("kind", "MANUAL_REFUND").header("Authorization", ownerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(0));
        String outbound = "private-outbound-" + order;
        command(partial.eventId(), "history-record", "RECORD_REFUND", 1, outbound).andExpect(status().isOk());
        String refunded = mvc.perform(get(history).with(request -> { request.setRemoteAddr(clientIp); return request; }).param("kind", "MANUAL_REFUND").header("Authorization", ownerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].amount").value(-4000))
                .andExpect(jsonPath("$.data.items[0].id").isNotEmpty()).andExpect(jsonPath("$.data.items[0].reference").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        assertThat(refunded).doesNotContain(outbound, "private-review-", "incoming-private-");
        mvc.perform(get(history).with(request -> { request.setRemoteAddr(clientIp); return request; }).param("kind", "PROVIDER_PAYMENT").header("Authorization", ownerToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.page.totalElements").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("payment:" + partial.eventId()))
                .andExpect(jsonPath("$.data.items[0].resolutionState").value("REFUND_RECORDED"));
    }

    private PaymentSettlementDto park() {
        var paid = fund(10000, "parked-" + order);
        var claim = recovery.claim(new Candidate(Kind.SETTLEMENT, farm, order, paid.eventId())).orElseThrow();
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        recovery.settle(claim);
        assertThat(settlementState(paid)).isEqualTo("REQUIRES_RECONCILIATION");
        return paid;
    }

    private PaymentSettlementDto fund(long amount, String reference) {
        return settlements.accept("funds-fixture", new VerifiedPaymentEvent(orderCode, amount, "VND", "funds-" + order,
                reference, "00", true, null, "fixture-" + UUID.randomUUID()));
    }

    private String settlementState(PaymentSettlementDto paid) {
        return jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?", String.class, paid.settlementId());
    }

    private ResultActions command(UUID event, String key, String action, long version, String reference) throws Exception {
        return mvc.perform(post(path(farm, order, event)).with(request -> { request.setRemoteAddr(clientIp); return request; }).header("Authorization", "Bearer " + tokens.generateToken(admin))
                .header("Idempotency-Key", key).contentType("application/json").content(body(action, version, reference)));
    }

    private static String path(UUID farm, UUID order, UUID event) {
        return "/admin/payments/event-resolutions/" + farm + "/" + order + "/" + event;
    }

    private static String body(String action, long version, String reference) {
        return "{\"action\":\"" + action + "\",\"expectedVersion\":" + version + ",\"reconciledAndUndisputed\":true,"
                + "\"transferVerified\":true,\"evidenceReference\":\"" + reference + "\",\"reason\":\"Verified funds reviewed\"}";
    }
}
