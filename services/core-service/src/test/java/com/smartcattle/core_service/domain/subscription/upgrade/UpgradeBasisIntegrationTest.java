package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(properties = "app.subscription.renewal.window-days=-1")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UpgradeBasisIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired UpgradeBasisRepository basis;
    @Autowired PlatformTransactionManager transactions;
    private UUID farm;
    private UUID plan;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name = "upgrade_basis_" + UUID.randomUUID();
        User owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID(); plan = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Upgrade basis fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        jdbc.update("""
                INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status)
                VALUES (?,?,'Original paid offer',10000,'VND',1,'ACTIVE')
                """, plan, "BASIS_" + plan);
        EntitlementTestFixtures.configure(jdbc, plan);
        request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    @AfterEach void clear() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void appliedPaymentProvidesRecognizedValueAndACaptureThatReplaysWithoutMintingCredit() {
        UUID order = pay(Operation.PURCHASE);
        var first = tx(() -> basis.requireCoverage(farm, Instant.now()));
        assertThat(first).hasSize(1);
        assertThat(first.getFirst().sourceOrderId()).isEqualTo(order);
        assertThat(first.getFirst().recognizedVnd()).isEqualTo(10_000);
        assertThat(first.getFirst().billingPeriodMonths()).isEqualTo(1);
        assertThat(tx(() -> basis.requireCoverage(farm, Instant.now()))).isEqualTo(first);
        assertThat(captured()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm))
                .isZero();
    }

    @Test void laterCatalogPricePeriodOrActivationChangesDoNotRepricePurchasedValue() {
        pay(Operation.PURCHASE);
        jdbc.update("UPDATE service_plans SET price=90000,billing_period_months=12,status='DISABLED' WHERE id=?", plan);
        var coverage = tx(() -> basis.requireCoverage(farm, Instant.now()));
        assertThat(coverage.getFirst().recognizedVnd()).isEqualTo(10_000);
        assertThat(coverage.getFirst().billingPeriodMonths()).isEqualTo(1);
    }

    @Test void prepaidRenewalIsASeparateSourceEvenWhenItExtendsOneSubscription() {
        pay(Operation.PURCHASE);
        UUID renewal = pay(Operation.RENEW);
        var coverage = tx(() -> basis.requireCoverage(farm, Instant.now()));
        assertThat(coverage).hasSize(2);
        assertThat(coverage.getLast().sourceOrderId()).isEqualTo(renewal);
        assertThat(coverage.getFirst().end()).isEqualTo(coverage.getLast().start());
        Instant half = coverage.getFirst().start().plus(Duration.between(coverage.getFirst().start(), coverage.getFirst().end()).dividedBy(2));
        assertThat(new UpgradeProration().unusedValue(coverage.stream().map(value ->
                new UpgradeProration.PaidSegment(value.termId(), value.start(), value.end(), value.recognizedVnd())).toList(), half))
                .isEqualTo(15_000);
        assertThat(captured()).isEqualTo(2);
    }

    @Test void coverageWithoutItsPaidSourceRequiresReconciliationNotZeroValueFallback() {
        pay(Operation.PURCHASE);
        jdbc.update("UPDATE farm_entitlement_terms SET source_order_id=NULL WHERE farm_id=?", farm);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
        assertThat(captured()).isZero();
    }

    @Test void aSettlementNoLongerAppliedCannotAuthorizeCreditFromItsOldTerm() {
        UUID order = pay(Operation.PURCHASE);
        jdbc.update("UPDATE subscription_payment_settlements SET status='RETRYABLE' WHERE subscription_order_id=?", order);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
        assertThat(captured()).isZero();
    }

    @Test void aBadFutureSourceCannotBeSilentlyOmittedFromTheCreditQuote() {
        pay(Operation.PURCHASE);
        UUID renewal = pay(Operation.RENEW);
        jdbc.update("UPDATE subscription_payment_settlements SET status='RETRYABLE' WHERE subscription_order_id=?", renewal);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
        assertThat(captured()).isZero();
    }

    @Test void snapshotsAreImmutableAndAlteredPaymentEvidenceCannotRewriteThem() {
        UUID order = pay(Operation.PURCHASE);
        var coverage = tx(() -> basis.requireCoverage(farm, Instant.now()));
        UUID term = coverage.getFirst().termId();
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_monetary_segments SET recognized_vnd=1 WHERE term_id=?", term))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM subscription_monetary_segments WHERE term_id=?", term))
                .isInstanceOf(DataAccessException.class);
        jdbc.update("UPDATE subscription_payment_settlements SET paid_amount=1 WHERE subscription_order_id=?", order);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT recognized_vnd FROM subscription_monetary_segments WHERE term_id=?", Long.class, term))
                .isEqualTo(10_000);
    }

    @Test void overlappingPurchasedTermsAreNotSummedIntoExtraCredit() {
        pay(Operation.PURCHASE);
        UUID renewal = pay(Operation.RENEW);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=CURRENT_TIMESTAMP-INTERVAL '1 minute' WHERE source_order_id=?", renewal);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
        assertThat(captured()).isZero();
    }

    @Test void unknownFarmOrNoCurrentPaidCoverageCannotReuseAnotherFarmsValue() {
        pay(Operation.PURCHASE);
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other basis farm')", foreign);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(foreign, Instant.now()))).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(UUID.randomUUID(), Instant.now()))).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=CURRENT_TIMESTAMP-INTERVAL '2 months',expires_at=CURRENT_TIMESTAMP-INTERVAL '1 month' WHERE farm_id=?", farm);
        assertThatThrownBy(() -> tx(() -> basis.requireCoverage(farm, Instant.now()))).isInstanceOf(AppException.class);
    }

    @Test void shiftedFutureDatesPreserveTheirPaidBasisButRemainVisibleInFreshCoverage() {
        pay(Operation.PURCHASE);
        UUID renewal = pay(Operation.RENEW);
        var coverage = tx(() -> basis.requireCoverage(farm, Instant.now()));
        Instant shifted = coverage.getLast().start().plusSeconds(86400);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=effective_at+INTERVAL '1 day',expires_at=expires_at+INTERVAL '1 day' WHERE source_order_id=?", renewal);
        var updated = tx(() -> basis.requireCoverage(farm, Instant.now()));
        assertThat(updated.getLast().start()).isEqualTo(shifted);
        assertThat(updated.getLast().recognizedVnd()).isEqualTo(10_000);
    }

    private UUID pay(Operation operation) {
        UUID order = orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(plan, 0L, operation)).id();
        var ticket = dispatch.begin(farm, order, "upgrade-basis-test", URI.create("https://app.example.test/cancel"),
                URI.create("https://app.example.test/return"));
        String reference = "basis-" + UUID.randomUUID();
        dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), 10000, reference,
                URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr"));
        var event = new VerifiedPaymentEvent(ticket.request().orderCode(), 10000, "VND", reference, reference, "00", true,
                "2026-11-09 00:00:00", "fixture-hash-" + reference);
        var accepted = settlements.accept("upgrade-basis-test", event);
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
        return order;
    }

    private int captured() {
        return jdbc.queryForObject("SELECT count(*) FROM subscription_monetary_segments WHERE farm_id=?", Integer.class, farm);
    }

    private <T> T tx(Supplier<T> work) {
        return new TransactionTemplate(transactions).execute(status -> work.get());
    }
}
