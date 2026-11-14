package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.api.AuthenticationOrigin;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Choice;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Confirm;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.Outcome;
import com.smartcattle.core_service.domain.subscription.upgrade.PaidUpgradeResolutionDtos.RecordRefund;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real local monetary records and authority, fake provider evidence only; no HTTP payment or refund. */
@SpringBootTest(properties = "app.subscription.upgrades.enabled=true")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PaidUpgradeResolutionIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void schema(DynamicPropertyRegistry r) { SCHEMA.bind(r); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired PaymentRecoveryService recovery;
    @Autowired UpgradeQuoteService quotes;
    @Autowired UpgradeCheckoutService checkout;
    @Autowired EntitlementResolver policies;
    @Autowired PaidUpgradeResolutionService resolutions;
    @Autowired PlatformTransactionManager transactions;
    @Autowired MockMvc mvc;
    @Autowired JwtService tokens;
    @MockitoBean(name = "subscriptionUpgradeClock") Clock clock;
    @MockitoSpyBean SubscriptionUpgradeProperties upgradeFlags;
    private User owner;
    private UUID farm, original, target;
    private Instant at;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name = "resolution_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID(); original = UUID.randomUUID(); target = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Payment resolution fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner.getId());
        plan(original, 10000, 50); plan(target, 20000, 100);
        request = new ServletRequestAttributes(new MockHttpServletRequest()); RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        UUID first = orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(original, 0L, Operation.PURCHASE)).id();
        assertThat(settlements.apply(fund(first, 10000, Instant.now().toString()).eventId()).state()).isEqualTo("APPLIED");
        at = Instant.now().truncatedTo(ChronoUnit.MICROS);
        jdbc.update("UPDATE farm_subscriptions SET started_at=?,expires_at=? WHERE farm_id=?", Timestamp.from(at.minus(Duration.ofDays(15))), Timestamp.from(at.plus(Duration.ofDays(15))), farm);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=?,expires_at=? WHERE farm_id=?", Timestamp.from(at.minus(Duration.ofDays(15))), Timestamp.from(at.plus(Duration.ofDays(15))), farm);
        when(clock.instant()).thenReturn(at);
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted(); }

    @Test void customerChoiceAloneDoesNotCreditFundsOrChangePurchasedRights() {
        var quote = quotes.prepare(farm, UUID.randomUUID().toString(), new UpgradeQuoteRequest(target, 0L));
        UUID order = checkout.prepare(farm, quote.id()).id();
        var paid = fund(order, 5000, null);
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        var choice = resolutions.request(farm, order, "fixture-choice", new PaidUpgradeResolutionDtos.Choose(
                PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0L, "Prefer service credit after payment reconciliation"));
        assertThat(choice.version()).isEqualTo(1);
        assertThat(choice.paidAmountVnd()).isEqualTo(5000);
        assertThat(choice.choice()).isEqualTo(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT);
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(policies.resolve(farm, at).planId()).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_applications WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
    }

    @Test void exactReplayRetainsItsOriginalChoiceAfterAnAmendment() {
        var paid = parked();
        var first = resolutions.request(farm, paid.orderId(), "first", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0));
        var amended = resolutions.request(farm, paid.orderId(), "second", choose(PaidUpgradeResolutionDtos.Choice.MANUAL_REFUND, 1));
        assertThat(amended.version()).isEqualTo(2);
        assertThat(amended.resolutionId()).isEqualTo(first.resolutionId());
        assertThat(resolutions.request(farm, paid.orderId(), "first", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0))).isEqualTo(first);
        assertThat(resolutions.request(farm, paid.orderId(), "second", choose(PaidUpgradeResolutionDtos.Choice.MANUAL_REFUND, 1))).isEqualTo(amended);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_resolution_choices WHERE resolution_id=?", Integer.class, first.resolutionId())).isEqualTo(2);
    }

    @Test void expiredCoverageOnlyAllowsManualRefundAndDoesNotMintStrandedCredit() {
        var paid = parked();
        when(clock.instant()).thenReturn(at.plus(Duration.ofDays(40)));
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "expired-credit", choose(Choice.FARM_CREDIT, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(resolutions.request(farm, paid.orderId(), "expired-refund", choose(Choice.MANUAL_REFUND, 0)).choice()).isEqualTo(Choice.MANUAL_REFUND);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void lostCoverageBetweenChoiceAndConfirmationRejectsCreditButPreservesOriginalReceipt() {
        var paid = parked();
        var choice = choose(Choice.FARM_CREDIT, 0);
        var originalReceipt = resolutions.request(farm, paid.orderId(), "before-expiry", choice);
        when(clock.instant()).thenReturn(at.plus(Duration.ofDays(40)));
        signInOperator();
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "after-expiry",
                new Confirm(1L, Choice.FARM_CREDIT, true, "EXPIRED-COVERAGE", "Reviewed existing paid funds")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        signInOwner();
        assertThat(resolutions.request(farm, paid.orderId(), "before-expiry", choice)).isEqualTo(originalReceipt);
        assertThat(resolutions.request(farm, paid.orderId(), "fallback-refund", choose(Choice.MANUAL_REFUND, 1)).version()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void noHigherOfferPreventsNewFarmCreditWithoutChangingTheExistingBalance() {
        var paid = parked();
        // A cheaper/equivalent policy is not an upgrade even if its price/name looks higher.
        // This class owns a disposable schema; remove higher policies left by its earlier fixtures as well.
        jdbc.update("UPDATE service_plans SET entitlement_policy=(SELECT entitlement_policy FROM service_plans WHERE id=?) WHERE is_default=false", original);
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "no-upgrade", choose(Choice.FARM_CREDIT, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(resolutions.request(farm, paid.orderId(), "refund-instead", choose(Choice.MANUAL_REFUND, 0)).choice()).isEqualTo(Choice.MANUAL_REFUND);
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void disappearingHigherOfferBetweenChoiceAndConfirmationRequiresExplicitRefundAmendment() {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "had-offer", choose(Choice.FARM_CREDIT, 0));
        jdbc.update("UPDATE service_plans SET entitlement_policy=(SELECT entitlement_policy FROM service_plans WHERE id=?) WHERE is_default=false", original);
        signInOperator();
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "lost-offer",
                new Confirm(1L, Choice.FARM_CREDIT, true, "OFFER-REMOVED", "Reviewed the current catalog")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        signInOwner();
        assertThat(resolutions.request(farm, paid.orderId(), "manual-amendment", choose(Choice.MANUAL_REFUND, 1)).version()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void changedReplayAndStaleVersionCannotReplaceCustomerChoice() {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "first", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0));
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "first", choose(PaidUpgradeResolutionDtos.Choice.MANUAL_REFUND, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "stale", choose(PaidUpgradeResolutionDtos.Choice.MANUAL_REFUND, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.queryForObject("SELECT current_version FROM subscription_payment_resolutions WHERE order_id=?", Long.class, paid.orderId())).isEqualTo(1);
    }

    @Test void workerAndForeignFarmCannotChooseHowToResolveOwnersPayment() {
        var paid = parked();
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other owned fixture')", foreign);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), foreign, owner.getId());
        assertThatThrownBy(() -> resolutions.request(foreign, paid.orderId(), "foreign", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        String name = "worker_" + UUID.randomUUID();
        var worker = users.saveAndFlush(User.builder().username(name).password("fixture-only").build());
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FIELD_WORKER')", UUID.randomUUID(), farm, worker.getId());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(worker, null, List.of()));
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "worker", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_resolutions WHERE order_id=?", Integer.class, paid.orderId())).isZero();
    }

    @Test void unpaidCheckoutCannotBecomeCashCreditOrRefundRequest() {
        var quote = quotes.prepare(farm, UUID.randomUUID().toString(), new UpgradeQuoteRequest(target, 0L));
        UUID order = checkout.prepare(farm, quote.id()).id();
        assertThatThrownBy(() -> resolutions.request(farm, order, "unpaid", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test void requestAndImmutableHistoryRollBackTogether() {
        var paid = parked();
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            resolutions.request(farm, paid.orderId(), "rollback", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0));
            throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture rollback");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_payment_resolutions WHERE order_id=?", Integer.class, paid.orderId())).isZero();
        var receipt = resolutions.request(farm, paid.orderId(), "rollback", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0));
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_payment_resolution_choices SET choice='MANUAL_REFUND' WHERE resolution_id=?", receipt.resolutionId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Payment resolution history is immutable");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM subscription_payment_resolutions WHERE id=?", receipt.resolutionId()))
                .isInstanceOf(DataAccessException.class).hasMessageContaining("Payment resolution binding is immutable");
    }

    @Test void laterSignedTimeIsRetainedWithoutResumingPaymentAfterCustomerChoosesResolution() {
        var paid = parked();
        assertThat(jdbc.queryForObject("SELECT reconciliation_reason FROM subscription_upgrade_quotes WHERE checkout_order_id=?", String.class, paid.orderId())).isEqualTo("TIME_UNPROVEN");
        resolutions.request(farm, paid.orderId(), "pending", choose(PaidUpgradeResolutionDtos.Choice.FARM_CREDIT, 0));
        supplyTime(paid);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_time_evidence WHERE payment_event_id=?", Integer.class, paid.eventId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?", String.class, paid.settlementId())).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(policies.resolve(farm, at).planId()).isEqualTo(original);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_applications WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void signedTimeWithoutCustomerResolutionStillResumesTheOriginalPayment() {
        var paid = parked();
        assertThat(jdbc.queryForObject("SELECT reconciliation_reason FROM subscription_upgrade_quotes WHERE checkout_order_id=?", String.class, paid.orderId())).isEqualTo("TIME_UNPROVEN");
        supplyTime(paid);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?", String.class, paid.settlementId())).isEqualTo("VERIFIED_PENDING_APPLY");
    }

    @Test void operatorCreditsOnlyTheVerifiedCashOnceAndAllowsANewQuoteWithoutApplyingOldUpgrade() {
        var paid = parked();
        var chosen = resolutions.request(farm, paid.orderId(), "credit-choice", choose(Choice.FARM_CREDIT, 0));
        signInOperator();
        var decision = new Confirm(chosen.version(), Choice.FARM_CREDIT, true, "CASE-SC-5000", "Verified settled payment and no open dispute");
        var receipt = resolutions.confirm(farm, paid.orderId(), "credit-confirm", decision);
        assertThat(receipt.outcome()).isEqualTo(Outcome.CREDITED);
        assertThat(receipt.paidAmountVnd()).isEqualTo(5000);
        assertThat(resolutions.confirm(farm, paid.orderId(), "credit-confirm", decision)).isEqualTo(receipt);
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "credit-confirm",
                new Confirm(chosen.version(), Choice.FARM_CREDIT, true, "CHANGED-CASE", "Different evidence")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(5000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT settlement_applied_at IS NULL FROM subscription_orders WHERE id=?", Boolean.class, paid.orderId())).isTrue();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("RESOLVED_WITHOUT_APPLICATION");
        assertThat(policies.resolve(farm, at).planId()).isEqualTo(original);
        signInOwner();
        var next = quotes.prepare(farm, "new-quote-after-resolution", new UpgradeQuoteRequest(target, 0L));
        assertThat(next.cashDueVnd()).isZero();
        assertThat(next.existingCreditReservedVnd()).isEqualTo(5000);
    }

    @Test void ownerAndStaleSuperAdminAuthoritiesCannotConfirmCustomerChoice() {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "credit-choice", choose(Choice.FARM_CREDIT, 0));
        var decision = new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-SC-5000", "Verified settled payment and no open dispute");
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "not-admin", decision)).isInstanceOf(AccessDeniedException.class);
        UUID admin = signInOperator();
        jdbc.update("UPDATE users SET platform_role=NULL WHERE id=?", admin);
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "stale-role", decision))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
    }

    @Test void manualRefundIsFrozenBeforeExternalTransferAndRecordsAnOutcomeWithoutCredit() {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "refund-choice", choose(Choice.MANUAL_REFUND, 0));
        signInOperator();
        var transfer = new RecordRefund(1L, true, "REFUND-BANK-CASE-001");
        assertThatThrownBy(() -> resolutions.recordRefund(farm, paid.orderId(), "early-record", transfer))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        var decision = new Confirm(1L, Choice.MANUAL_REFUND, true, "CASE-SC-REFUND", "Verified settled payment and no open dispute");
        var approved = resolutions.confirm(farm, paid.orderId(), "approve-refund", decision);
        assertThat(approved.outcome()).isEqualTo(Outcome.REFUND_APPROVED);
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        signInOwner();
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "too-late", choose(Choice.FARM_CREDIT, 1)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        signInOperator();
        var recorded = resolutions.recordRefund(farm, paid.orderId(), "record-refund", transfer);
        assertThat(recorded.outcome()).isEqualTo(Outcome.REFUND_RECORDED);
        assertThat(resolutions.recordRefund(farm, paid.orderId(), "record-refund", transfer)).isEqualTo(recorded);
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("RESOLVED_WITHOUT_APPLICATION");
        assertThat(policies.resolve(farm, at).planId()).isEqualTo(original);
    }

    @Test void operatorDecisionRollsBackWithCashCreditAndDoesNotLockTheRequestForever() {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "credit-choice", choose(Choice.FARM_CREDIT, 0));
        signInOperator();
        var decision = new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-SC-ROLLBACK", "Verified settlement and dispute status");
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            resolutions.confirm(farm, paid.orderId(), "rollback-confirm", decision);
            throw new IllegalStateException("fixture confirmation rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture confirmation rollback");
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(resolutions.confirm(farm, paid.orderId(), "rollback-confirm", decision).outcome()).isEqualTo(Outcome.CREDITED);
    }

    @Test void concurrentOperatorConfirmationsCannotBothCreditTheSameCash() throws Exception {
        var paid = parked();
        resolutions.request(farm, paid.orderId(), "credit-choice", choose(Choice.FARM_CREDIT, 0));
        var firstOperator = newOperator();
        var secondOperator = newOperator();
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> confirmConcurrent(paid, firstOperator, "first", start));
            var second = executor.submit(() -> confirmConcurrent(paid, secondOperator, "second", start));
            start.countDown();
            assertThat(List.of(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(5000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void externalRefundReferenceCannotBeReusedAcrossOrdersEvenWithDifferentCasing() {
        var first = parked();
        resolutions.request(farm, first.orderId(), "first-refund", choose(Choice.MANUAL_REFUND, 0));
        signInOperator();
        var decision = new Confirm(1L, Choice.MANUAL_REFUND, true, "RECONCILED-CASE", "Verified settled payment and no open dispute");
        resolutions.confirm(farm, first.orderId(), "approve", decision);
        resolutions.recordRefund(farm, first.orderId(), "record", new RecordRefund(1L, true, "External-Transfer-123"));
        signInOwner();
        var second = parked();
        resolutions.request(farm, second.orderId(), "second-refund", choose(Choice.MANUAL_REFUND, 0));
        signInOperator();
        resolutions.confirm(farm, second.orderId(), "approve", decision);
        assertThatThrownBy(() -> resolutions.recordRefund(farm, second.orderId(), "record",
                new RecordRefund(1L, true, "external-transfer-123")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        signInOwner();
        assertThat(resolutions.status(farm, second.orderId()).state()).isEqualTo(PaidUpgradeResolutionDtos.State.REFUND_APPROVED);
        assertThat(settlements.apply(second.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
    }

    @Test void disablingUpgradesPreservesRecordedIntentButBlocksNewMonetaryDecisions() {
        var paid = parked();
        var choice = choose(Choice.FARM_CREDIT, 0);
        var originalReceipt = resolutions.request(farm, paid.orderId(), "flag-off-existing", choice);
        doReturn(false).when(upgradeFlags).enabled();
        assertThat(resolutions.request(farm, paid.orderId(), "flag-off-existing", choice)).isEqualTo(originalReceipt);
        assertThat(resolutions.status(farm, paid.orderId()).state()).isEqualTo(PaidUpgradeResolutionDtos.State.REQUESTED);
        assertThatThrownBy(() -> resolutions.request(farm, paid.orderId(), "flag-off-new", choose(Choice.MANUAL_REFUND, 1)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        signInOperator();
        assertThatThrownBy(() -> resolutions.confirm(farm, paid.orderId(), "flag-off-confirm",
                new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-FLAG-OFF", "Verified payment evidence")))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isZero();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
    }

    private boolean confirmConcurrent(PaymentSettlementDto payment, User operator, String key, CountDownLatch start)
            throws InterruptedException {
        authenticateOperator(operator);
        try {
            assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
            resolutions.confirm(farm, payment.orderId(), key,
                    new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-RACE-5000", "Matched payment and confirmed no dispute"));
            return true;
        } catch (AppException conflict) {
            assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
            return false;
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test void choosingResolutionFencesAnAlreadyClaimedRecoveryAndRetiresTheCustomerCheckoutLink() {
        var quote = quotes.prepare(farm, UUID.randomUUID().toString(), new UpgradeQuoteRequest(target, 0L));
        UUID order = checkout.prepare(farm, quote.id()).id();
        var paid = fund(order, 5000, null);
        var claim = recovery.claim(new Candidate(Kind.SETTLEMENT, farm, order, paid.eventId())).orElseThrow();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(checkoutLink(order).link()).isNotNull(); // Positive control: the existing dispatch is still bound.
        resolutions.request(farm, order, "credit-choice", choose(Choice.FARM_CREDIT, 0));
        assertThat(recovery.settle(claim)).isFalse();
        assertThatThrownBy(() -> checkoutLink(order)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        signInOperator();
        resolutions.confirm(farm, order, "confirm", new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-5000", "Reconciled without dispute"));
        signInOwner();
        assertThatThrownBy(() -> checkoutLink(order)).isInstanceOfSatisfying(AppException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }

    @Test void verifiedMoneyAfterUnpaidClosureCanBeResolvedWithoutTouchingNewCheckout() {
        var quote = quotes.prepare(farm, "closed-quote", new UpgradeQuoteRequest(target, 0L));
        UUID order = checkout.prepare(farm, quote.id()).id();
        Ticket pending = providerLink(order, 5000);
        dispatch.recordObservation(pending, new Observation(pending.request().orderCode(), 5000,
                pending.link().paymentLinkId(), "CANCELLED", 0, 5000));
        assertThat(quotes.get(farm, quote.id()).status()).isEqualTo("CANCELLED");
        var next = quotes.prepare(farm, "new-open-quote", new UpgradeQuoteRequest(target, 0L));
        UUID nextOrder = checkout.prepare(farm, next.id()).id();
        var paid = accept(pending, Instant.now().toString());
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        resolutions.request(farm, order, "late-credit-choice", choose(Choice.FARM_CREDIT, 0));
        signInOperator();
        var receipt = resolutions.confirm(farm, order, "late-credit-confirm",
                new Confirm(1L, Choice.FARM_CREDIT, true, "CASE-LATE-5000", "Verified funds after unpaid observation"));
        assertThat(receipt.outcome()).isEqualTo(Outcome.CREDITED);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, nextOrder)).isEqualTo("PREPARED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, next.id())).isEqualTo("HELD");
        assertThat(policies.resolve(farm, at).planId()).isEqualTo(original);
    }

    @Test void currentOwnerOfSuspendedFarmCanRequestResolutionButCannotPrepareNewOrders() {
        var paid = parked();
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        assertThatThrownBy(() -> orders.prepare(farm, "suspended-new-order", new PrepareSubscriptionOrderRequest(target, 0L, Operation.PURCHASE)))
                .isInstanceOfSatisfying(AppException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        var receipt = resolutions.request(farm, paid.orderId(), "suspended-refund", choose(Choice.MANUAL_REFUND, 0));
        assertThat(receipt.choice()).isEqualTo(Choice.MANUAL_REFUND);
        assertThat(jdbc.queryForObject("SELECT status FROM farms WHERE id=?", String.class, farm)).isEqualTo("SUSPENDED");
    }

    @Test void jwtEndpointsSeparateOwnerChoiceOperatorApprovalAndPublicStatus() throws Exception {
        var paid = parked();
        String ownerToken = "Bearer " + tokens.generateToken(owner);
        String operatorToken = "Bearer " + tokens.generateToken(newOperator());
        String path = "/farms/" + farm + "/subscription/orders/" + paid.orderId() + "/payment-resolution";
        String operator = "/admin/payments/resolutions/" + farm + "/" + paid.orderId();
        mvc.perform(get(path).header("Authorization", ownerToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("ELIGIBLE"))
                .andExpect(jsonPath("$.data.version").value(0))
                .andExpect(jsonPath("$.data.paidAmountVnd").value(5000));
        String choose = """
                {"choice":"FARM_CREDIT","expectedVersion":0,"reason":"Use verified funds for the farm"}
                """;
        mvc.perform(post(path).header("Authorization", ownerToken).header("X-Farm-Id", UUID.randomUUID())
                        .header("Idempotency-Key", "wrong-selector").contentType(MediaType.APPLICATION_JSON).content(choose))
                .andExpect(status().isBadRequest());
        mvc.perform(post(path).header("Authorization", ownerToken).header("Idempotency-Key", "http-choice")
                        .contentType(MediaType.APPLICATION_JSON).content(choose))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        mvc.perform(get("/admin/payments/resolutions").header("Authorization", ownerToken)).andExpect(status().isForbidden());
        mvc.perform(get("/admin/payments/resolutions").header("Authorization", operatorToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.orderId == '" + paid.orderId() + "')]").isNotEmpty());
        String confirm = """
                {"expectedVersion":1,"choice":"FARM_CREDIT","reconciledAndUndisputed":true,"evidenceReference":"CASE-HTTP-5000","reason":"Matched payment and checked disputes"}
                """;
        mvc.perform(post(operator + "/confirm").header("Authorization", ownerToken).header("Idempotency-Key", "denied")
                        .contentType(MediaType.APPLICATION_JSON).content(confirm)).andExpect(status().isForbidden());
        mvc.perform(post(operator + "/confirm").header("Authorization", operatorToken).header("Idempotency-Key", "oversize")
                        .contentType(MediaType.APPLICATION_JSON).content(" ".repeat(16385))).andExpect(status().isContentTooLarge());
        mvc.perform(post(operator + "/confirm").header("Authorization", operatorToken).header("Idempotency-Key", "http-confirm")
                        .contentType(MediaType.APPLICATION_JSON).content(confirm))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("CREDITED"));
        mvc.perform(get(path).header("Authorization", ownerToken)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state").value("CREDITED")).andExpect(jsonPath("$.data.evidenceReference").doesNotExist());
    }

    private Ticket checkoutLink(UUID order) {
        return dispatch.begin(farm, order, "resolution-fixture", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
    }

    private UUID signInOperator() {
        var admin = newOperator();
        authenticateOperator(admin);
        return admin.getId();
    }

    private void authenticateOperator(User admin) {
        var authentication = new UsernamePasswordAuthenticationToken(admin, null, List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
        authentication.setDetails(new AuthenticationOrigin(admin.getId(), admin.getTokenVersion(), admin.getAuthenticationGeneration()));
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    private User newOperator() {
        return users.saveAndFlush(User.builder().username("admin_" + UUID.randomUUID()).password("fixture-only")
                .platformRole(PlatformRole.SUPER_ADMIN).authenticationGeneration(1).build());
    }

    private void signInOwner() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
    }

    private void supplyTime(PaymentSettlementDto paid) {
        Instant observed = jdbc.queryForObject("SELECT dispatched_at FROM subscription_orders WHERE id=?", Timestamp.class, paid.orderId()).toInstant();
        var incoming = jdbc.queryForObject("SELECT * FROM subscription_payment_events WHERE id=?", (row, n) -> new VerifiedPaymentEvent(
                row.getLong("provider_order_code"), row.getLong("amount"), row.getString("currency"), row.getString("payment_link_id"),
                row.getString("provider_reference"), row.getString("provider_code"), row.getBoolean("provider_success"), observed.toString(),
                "signed-time-" + UUID.randomUUID()), paid.eventId());
        settlements.accept("resolution-fixture", incoming);
    }

    private PaidUpgradeResolutionDtos.Choose choose(PaidUpgradeResolutionDtos.Choice choice, long version) {
        return new PaidUpgradeResolutionDtos.Choose(choice, version, "Owner selected resolution after reviewing payment");
    }
    private PaymentSettlementDto parked() {
        var quote = quotes.prepare(farm, UUID.randomUUID().toString(), new UpgradeQuoteRequest(target, 0L));
        UUID order = checkout.prepare(farm, quote.id()).id();
        var paid = fund(order, 5000, null);
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        return paid;
    }

    private PaymentSettlementDto fund(UUID order, long amount, String time) {
        return accept(providerLink(order, amount), time);
    }
    private Ticket providerLink(UUID order, long amount) {
        var ticket = dispatch.begin(farm, order, "resolution-fixture", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        return dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), amount, "resolution-" + UUID.randomUUID(),
                URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr"));
    }
    private PaymentSettlementDto accept(Ticket ticket, String time) {
        String reference = ticket.link().paymentLinkId();
        return settlements.accept(ticket.channel(), new VerifiedPaymentEvent(ticket.request().orderCode(), ticket.request().amount(),
                "VND", reference, reference, "00", true, time, "fixture-" + reference));
    }
    private void plan(UUID id, int amount, int cattle) {
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Resolution fixture',?,'VND',1,'ACTIVE')", id, "RESOLUTION_" + id, amount);
        EntitlementTestFixtures.configure(jdbc, id);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,activeCattle}',to_jsonb(?::integer)) WHERE id=?", cattle, id);
    }
}
