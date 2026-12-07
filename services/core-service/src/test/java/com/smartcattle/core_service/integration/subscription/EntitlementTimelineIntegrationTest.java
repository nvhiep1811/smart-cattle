package com.smartcattle.core_service.integration.subscription;

import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.Capability;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.EntitlementPolicy;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyLimits;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicySnapshot;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementDtos.PolicyState;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementTermRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionChangeActivationService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.domain.subscription.usage.AiQuotaResolver;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiMeter;
import com.smartcattle.core_service.domain.subscription.usage.AiUsageDtos.AiUsagePolicyState;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = {"app.subscription.changes.scan-delay=PT24H", "app.subscription.renewal.window-days=-1"})
class EntitlementTimelineIntegrationTest {
    private static final Instant OCT = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant NOV = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant DEC = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant FUTURE_START = Instant.parse("2090-10-01T00:00:00Z");
    private static final Instant FUTURE_END = Instant.parse("2090-11-01T00:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired EntitlementTermRepository terms;
    @Autowired EntitlementResolver resolver;
    @Autowired AiQuotaResolver quotas;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired PlatformTransactionManager transactions;
    @Autowired SubscriptionChangeActivationService activation;
    private UUID farm;
    private UUID plan;
    private UUID subscription;
    private User owner;
    private ServletRequestAttributes attributes;
    private final List<UUID> plans = new ArrayList<>();

    @BeforeEach void setup() {
        String name = "timeline_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("unused").build());
        farm = UUID.randomUUID(); subscription = UUID.randomUUID(); plan = plan();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Timeline fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at,expires_at) VALUES (?,?,?,'ACTIVE',?,?)",
                subscription, farm, plan, Timestamp.from(Instant.now().minusSeconds(60)), Timestamp.from(FUTURE_END));
        attributes = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(attributes);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    @AfterEach void cleanup() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes();
        if (attributes != null) attributes.requestCompleted();
        if (farm != null) {
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN (SELECT 'payment-settlement:' || id FROM subscription_payment_settlements WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM email_outbox WHERE idempotency_key IN (SELECT 'subscription-change:' || id || ':applied' FROM farm_subscription_changes WHERE farm_id=?)", farm);
            EntitlementTestFixtures.cleanTerms(jdbc, farm);
            jdbc.update("DELETE FROM farm_subscription_cancellations WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_settlements WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_payment_events WHERE subscription_order_id IN (SELECT id FROM subscription_orders WHERE farm_id=?)", farm);
            jdbc.update("DELETE FROM farm_subscription_changes WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM subscription_orders WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_subscriptions WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farm_memberships WHERE farm_id=?", farm);
            jdbc.update("DELETE FROM farms WHERE id=?", farm);
        }
        plans.forEach(id -> jdbc.update("DELETE FROM service_plans WHERE id=?", id));
        if (owner != null) users.deleteById(owner.getId());
    }

    @Test void renewalDoesNotReplaceRunningPolicy() {
        PolicySnapshot policyA = snapshot(plan, 1, Capability.AI_AGENT, 50L);
        PolicySnapshot policyB = snapshot(plan, 2, Capability.AI_VISION, 5L);
        UUID first = storedOrder(plan); UUID renewal = storedOrder(plan);
        append(first, policyA, OCT, NOV); append(renewal, policyB, NOV, DEC);
        setPolicy(plan, "[]", 0L, 3);
        assertThat(resolver.resolve(farm, Instant.parse("2026-10-31T23:59:59.999999Z")).snapshot()).isEqualTo(policyA);
        assertThat(resolver.resolve(farm, NOV).snapshot()).isEqualTo(policyB);
        assertThatThrownBy(() -> resolver.resolve(UUID.randomUUID(), NOV)).isInstanceOf(AppException.class);
    }

    @Test void appendIsIdempotentButRejectsReplayWithDifferentPurchasedRightsAndOverlaps() {
        UUID first = storedOrder(plan);
        PolicySnapshot policy = snapshot(plan, 1, Capability.AI_AGENT, 50L);
        append(first, policy, OCT, NOV); append(first, policy, OCT, NOV);
        assertThat(countTerms()).isEqualTo(1);
        assertThatThrownBy(() -> append(first, snapshot(plan, 2, Capability.AI_VISION, 5L), OCT, NOV))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> append(storedOrder(plan), policy, OCT.plusSeconds(1), DEC))
                .isInstanceOf(AppException.class);
        assertThat(countTerms()).isEqualTo(1);
    }

    @Test void verifiedRenewalUsesPreparedSnapshotAndRollsBackAllMutationsTogether() {
        PolicySnapshot initial = snapshot(plan, 1, Capability.AI_AGENT, 50L);
        append(storedOrder(plan), initial, FUTURE_START, FUTURE_END);
        setPolicy(plan, "[\"AI_VISION\"]", 5L, 2);
        UUID renewal = prepare(Operation.RENEW, plan);
        UUID event = verify(renewal);
        setPolicy(plan, "[]", 0L, 3);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            settlements.apply(event);
            status.setRollbackOnly();
        });
        assertThat(countTerms()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE id=?", Instant.class, subscription)).isEqualTo(FUTURE_END);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE payment_event_id=?", String.class, event))
                .isEqualTo("VERIFIED_PENDING_APPLY");
        settlements.apply(event); settlements.apply(event);
        assertThat(countTerms()).isEqualTo(2);
        assertThat(resolver.resolve(farm, FUTURE_END.minusNanos(1000)).snapshot()).isEqualTo(initial);
        assertThat(resolver.resolve(farm, FUTURE_END).snapshot()).isEqualTo(monthlySnapshot(plan, 2, Capability.AI_VISION, 5L));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key IN (SELECT 'payment-settlement:' || id FROM subscription_payment_settlements WHERE farm_id=?)", Integer.class, farm)).isEqualTo(1);
    }

    @Test void renewalShiftsPaidQueuedChangesAndPreservesEachPolicyBeforeSchedulerActivation() {
        append(storedOrder(plan), snapshot(plan, 1, Capability.AI_AGENT, 50L), FUTURE_START, FUTURE_END);
        UUID next = plan(); setPolicy(next, "[\"AI_VISION\"]", 5L, 1);
        var first = dispatch(prepare(Operation.CHANGE, next), true);
        setPolicy(next, "[]", 0L, 2);
        var second = dispatch(prepare(Operation.CHANGE, next), true);
        setPolicy(plan, "[\"AI_AGENT\"]", 30L, 2);
        var renewal = dispatch(prepare(Operation.RENEW, plan), false);
        settlements.apply(accept(first));
        settlements.apply(accept(second));
        settlements.apply(accept(renewal));
        assertThat(resolver.resolve(farm, FUTURE_END).snapshot()).isEqualTo(monthlySnapshot(plan, 2, Capability.AI_AGENT, 30L));
        assertThat(resolver.resolve(farm, Instant.parse("2090-12-01T00:00:00Z")).snapshot()).isEqualTo(monthlySnapshot(next, 1, Capability.AI_VISION, 5L));
        assertThat(resolver.resolve(farm, Instant.parse("2090-12-30T23:59:59.999999Z")).snapshot()).isEqualTo(monthlySnapshot(next, 1, Capability.AI_VISION, 5L));
        assertThat(resolver.resolve(farm, Instant.parse("2090-12-31T00:00:00Z")).snapshot()).isEqualTo(monthlySnapshot(next, 2, null, 0L));
        assertThat(jdbc.queryForObject("SELECT MIN(effective_at) FROM farm_subscription_changes WHERE farm_id=?", Instant.class, farm))
                .isEqualTo(Instant.parse("2090-12-01T00:00:00Z"));
    }

    @Test void expiryAndCancellationResolveDefaultWithoutWaitingForStatusScheduler() {
        append(storedOrder(plan), snapshot(plan, 1, Capability.AI_AGENT, 50L), OCT, NOV);
        jdbc.update("UPDATE farm_subscriptions SET started_at=?,expires_at=? WHERE id=?", Timestamp.from(OCT), Timestamp.from(NOV), subscription);
        jdbc.update("INSERT INTO farm_subscription_cancellations(id,farm_id,subscription_id,requested_by,effective_at,requested_at,status) VALUES (?,?,?,?,?,?,'SCHEDULED')",
                UUID.randomUUID(), farm, subscription, owner.getId(), Timestamp.from(NOV), Timestamp.from(OCT));
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            UUID defaultPlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class);
            setPolicy(defaultPlan, "[]", 0L, 1);
            var resolved = resolver.resolve(farm, NOV);
            assertThat(resolved.planId()).isEqualTo(defaultPlan);
            assertThat(resolved.state()).isEqualTo(PolicyState.EXPLICIT);
            assertThat(resolved.snapshot().policy().limits().activeCattle()).isZero();
            assertThat(jdbc.queryForObject("SELECT status FROM farm_subscriptions WHERE id=?", String.class, subscription)).isEqualTo("ACTIVE");
            status.setRollbackOnly();
        });
    }

    @Test void overlappingRowsOrUncoveredPaidRightsAreUnavailableRatherThanSilentDefault() {
        assertThatThrownBy(() -> resolver.resolve(farm, FUTURE_START))
                .isInstanceOfSatisfying(AppException.class, error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        append(storedOrder(plan), snapshot(plan, 1, Capability.AI_AGENT, 50L), OCT, NOV);
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin) VALUES (?,?,?,?,?,'LEGACY_COMPAT')",
                UUID.randomUUID(), farm, plan, Timestamp.from(OCT), Timestamp.from(NOV));
        assertThatThrownBy(() -> resolver.resolve(farm, OCT)).isInstanceOf(AppException.class);
    }

    @Test void delayedActivationAndAdjacentSamePlanChangesKeepTheOriginalPaidBoundaries() {
        UUID next = plan();
        append(storedOrder(plan), snapshot(plan, 1, Capability.AI_AGENT, 50L), FUTURE_START, FUTURE_END);
        setPolicy(next, "[\"AI_VISION\"]", 5L, 1);
        UUID first = prepare(Operation.CHANGE, next);
        var firstIntent = dispatch(first, true);
        setPolicy(next, "[]", 0L, 2);
        UUID second = prepare(Operation.CHANGE, next);
        var secondIntent = dispatch(second, false);
        settlements.apply(accept(firstIntent));
        settlements.apply(accept(secondIntent));
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Instant firstStart = now.minus(Duration.ofDays(40));
        Instant secondStart = now.minus(Duration.ofDays(10));
        Instant lastExpiry = now.plus(Duration.ofDays(20));
        // Advance owned fixtures as one coherent timeline; do not mutate production clock.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
            jdbc.update("UPDATE farm_subscriptions SET started_at=?,expires_at=? WHERE id=?",
                    Timestamp.from(firstStart.minus(Duration.ofDays(30))), Timestamp.from(firstStart), subscription);
            jdbc.update("UPDATE farm_entitlement_terms SET effective_at=?,expires_at=? WHERE subscription_id=?",
                    Timestamp.from(firstStart.minus(Duration.ofDays(30))), Timestamp.from(firstStart), subscription);
            moveScheduled(first, firstStart, secondStart);
            moveScheduled(second, secondStart, lastExpiry);
        });
        var expected = monthlySnapshot(next, 2, null, 0L);
        assertThat(resolver.resolve(farm, now).snapshot()).isEqualTo(expected);
        activation.activateDue(); activation.activateDue();
        assertThat(resolver.resolve(farm, now).snapshot()).isEqualTo(expected);
        assertThat(countTerms()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_subscription_changes WHERE farm_id=? AND status='APPLIED'", Integer.class, farm)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", Instant.class, farm)).isEqualTo(lastExpiry);
    }

    @Test void latePaymentAfterCancellationGetsFullPreparedPolicyFromActualRecoveryTime() {
        setPolicy(plan, "[\"AI_VISION\"]", 5L, 2);
        UUID renewal = prepare(Operation.RENEW, plan);
        UUID event = verify(renewal);
        Instant due = Instant.now().minusSeconds(2).truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET status='EXPIRED',expires_at=? WHERE id=?", Timestamp.from(due), subscription);
        UUID defaultPlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class);
        jdbc.update("INSERT INTO farm_subscriptions(id,farm_id,service_plan_id,status,started_at) VALUES (?,?,?,'ACTIVE',?)",
                UUID.randomUUID(), farm, defaultPlan, Timestamp.from(due));
        jdbc.update("""
                INSERT INTO farm_subscription_cancellations(id,farm_id,subscription_id,requested_by,effective_at,
                    requested_at,status,resolved_at,resolution)
                VALUES (?,?,?,?,?,?,'APPLIED',?,'DEFAULT_ENROLLED')
                """, UUID.randomUUID(), farm, subscription, owner.getId(), Timestamp.from(due),
                Timestamp.from(due.minusSeconds(1)), Timestamp.from(due));
        setPolicy(plan, "[]", 0L, 3);
        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
        settlements.apply(event); settlements.apply(event);
        Instant after = Instant.now();
        assertThat(countTerms()).isEqualTo(1);
        var recovered = resolver.resolve(farm, after);
        assertThat(recovered.snapshot()).isEqualTo(monthlySnapshot(plan, 2, Capability.AI_VISION, 5L));
        assertThat(recovered.effectiveAt()).isBetween(before, after);
        assertThat(recovered.expiresAt()).isAfter(recovered.effectiveAt().plus(Duration.ofDays(27)));
        assertThat(jdbc.queryForObject("SELECT started_at FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", Instant.class, farm))
                .isEqualTo(recovered.effectiveAt());
    }

    @Test void purchasedPolicyDoesNotLeakIntoAnotherFarm() {
        append(storedOrder(plan), snapshot(plan, 1, Capability.AI_AGENT, 50L), OCT, NOV);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            UUID other = UUID.randomUUID();
            jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other timeline tenant')", other);
            UUID defaultPlan = jdbc.queryForObject("SELECT id FROM service_plans WHERE is_default=true", UUID.class);
            setPolicy(defaultPlan, "[]", 0L, 1);
            assertThat(resolver.resolve(other, OCT).snapshot().planId()).isEqualTo(defaultPlan);
            assertThat(resolver.resolve(farm, OCT).snapshot().planId()).isEqualTo(plan);
            status.setRollbackOnly();
        });
    }

    private void moveScheduled(UUID order, Instant start, Instant end) {
        jdbc.update("UPDATE farm_subscription_changes SET effective_at=?,expires_at=? WHERE farm_id=? AND source_order_id=?",
                Timestamp.from(start), Timestamp.from(end), farm, order);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=?,expires_at=? WHERE farm_id=? AND source_order_id=?",
                Timestamp.from(start), Timestamp.from(end), farm, order);
    }

    private UUID plan() {
        UUID id = UUID.randomUUID(); plans.add(id);
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Timeline plan',10000,'VND',1,'ACTIVE')", id, "TL_" + id);
        setPolicy(id, "[\"AI_AGENT\"]", 50L, 1);
        return id;
    }

    private void setPolicy(UUID id, String capabilities, long limit, long revision) {
        jdbc.update("UPDATE service_plans SET entitlement_policy=?::jsonb,entitlement_policy_revision=? WHERE id=?",
                "{\"schemaVersion\":2,\"capabilities\":" + capabilities + ",\"limits\":{\"activeCattle\":" + limit
                    + ",\"workerSeats\":10,\"aiAgentMonthly\":" + (capabilities.contains("AI_AGENT") ? 31 : 0)
                    + ",\"aiVisionMonthly\":" + (capabilities.contains("AI_VISION") ? 7 : 0) + "}}", revision, id);
    }

    private PolicySnapshot snapshot(UUID id, long revision, Capability capability, Long limit) {
        return new PolicySnapshot(id, revision, new EntitlementPolicy(1,
                capability == null ? Set.of() : Set.of(capability), new PolicyLimits(limit, 10L)));
    }

    private PolicySnapshot monthlySnapshot(UUID id, long revision, Capability capability, Long limit) {
        return new PolicySnapshot(id, revision, new EntitlementPolicy(2,
                capability == null ? Set.of() : Set.of(capability),
                new PolicyLimits(limit, 10L, capability == Capability.AI_AGENT ? 31L : 0L,
                        capability == Capability.AI_VISION ? 7L : 0L)));
    }

    @Test void delayedOldDispatchSettlementRetainsSchemaOneRightsUntilRenewalBoundary() {
        UUID oldOrder = prepare(Operation.RENEW, plan);
        var ticket = dispatch.begin(farm, oldOrder, "timeline-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        String link = "timeline-" + oldOrder;
        dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), 10000, link,
                URI.create("https://pay.example/" + oldOrder), "qr"));
        // Represent an already-dispatched pre-rollout order in this owned fixture only.
        String v1 = "{\"schemaVersion\":1,\"capabilities\":[\"AI_AGENT\"],\"limits\":{\"activeCattle\":50,\"workerSeats\":10}}";
        jdbc.update("UPDATE subscription_orders SET entitlement_policy_snapshot=?::jsonb WHERE id=?", v1, oldOrder);
        setPolicy(plan, "[\"AI_VISION\"]", 5L, 2);
        var replay = dispatch.begin(farm, oldOrder, "timeline-channel", URI.create("https://app.example/cancel"),
                URI.create("https://app.example/return"));
        assertThat(replay.token()).isEqualTo(ticket.token());
        UUID event = settlements.accept("timeline-channel", PaymentGatewayTestFixtures.recovered(ticket.request().orderCode(),
                10000, link, "timeline-ref-" + oldOrder)).eventId();
        settlements.apply(event); settlements.apply(event);
        var legacy = quotas.resolve(farm, AiMeter.AGENT, FUTURE_END);
        assertThat(legacy.state()).isEqualTo(AiUsagePolicyState.LEGACY_UNMETERED);
        assertThat(legacy.snapshot()).isEqualTo(snapshot(plan, 1, Capability.AI_AGENT, 50L));
        Instant boundary = legacy.purchasedCoverageEnd();
        assertThat(boundary).isEqualTo(Instant.parse("2090-12-01T00:00:00Z"));
        var oldTerm = jdbc.queryForMap("SELECT * FROM farm_entitlement_terms WHERE source_order_id=?", oldOrder);
        settlements.apply(verify(prepare(Operation.RENEW, plan)));
        assertThat(jdbc.queryForMap("SELECT * FROM farm_entitlement_terms WHERE source_order_id=?", oldOrder)).isEqualTo(oldTerm);
        assertThat(quotas.resolve(farm, AiMeter.AGENT, boundary.minusNanos(1000)).state())
                .isEqualTo(AiUsagePolicyState.LEGACY_UNMETERED);
        var renewed = quotas.resolve(farm, AiMeter.VISION, boundary);
        assertThat(renewed.state()).isEqualTo(AiUsagePolicyState.EXPLICIT);
        assertThat(renewed.limit()).isEqualTo(7);
        assertThat(renewed.snapshot()).isEqualTo(monthlySnapshot(plan, 2, Capability.AI_VISION, 5L));
    }

    private UUID storedOrder(UUID id) {
        UUID order = UUID.randomUUID();
        jdbc.update("INSERT INTO subscription_orders(id,farm_id,actor_id,idempotency_key,plan_id,plan_version,operation,offer,status,created_at,expires_at) VALUES (?,?,?,?,?,0,'PURCHASE','{}','EXPIRED',?,?)",
                order, farm, owner.getId(), "fixture-" + order, id, Timestamp.from(OCT.minusSeconds(60)), Timestamp.from(OCT));
        return order;
    }

    private void append(UUID order, PolicySnapshot policy, Instant start, Instant end) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
            terms.append(farm, policy.planId().equals(plan) ? subscription : null, order, policy, start, end);
        });
    }

    private UUID prepare(Operation operation, UUID selected) {
        return orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(selected, 0L, operation)).id();
    }

    private UUID verify(UUID order) {
        return accept(dispatch(order, false));
    }

    private Ticket dispatch(UUID order, boolean releaseCheckout) {
        var intent = dispatch.begin(farm, order, "timeline-channel", URI.create("https://app.example/cancel"), URI.create("https://app.example/return"));
        String link = "timeline-" + order;
        dispatch.complete(intent, new PaymentLink(intent.request().orderCode(), 10000, link, URI.create("https://pay.example/" + order), "qr"));
        if (releaseCheckout) {
            dispatch.recordObservation(intent, new Observation(intent.request().orderCode(), 10000, link, "CANCELLED", 0, 10000));
        }
        return intent;
    }

    private UUID accept(Ticket intent) {
        String link = "timeline-" + intent.orderId();
        return settlements.accept("timeline-channel", PaymentGatewayTestFixtures.recovered(intent.request().orderCode(), 10000, link, "timeline-ref-" + intent.orderId())).eventId();
    }

    private long countTerms() { return jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE farm_id=?", Long.class, farm); }
}
