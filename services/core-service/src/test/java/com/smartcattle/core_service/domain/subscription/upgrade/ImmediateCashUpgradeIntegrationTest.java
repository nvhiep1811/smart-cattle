package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.entity.PlatformRole;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentDispatchDtos.Ticket;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.Observation;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PaymentSettlementDto;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Candidate;
import com.smartcattle.core_service.domain.subscription.dto.PaymentRecoveryDtos.Kind;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.repository.PaymentDispatchRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.PaymentRecoveryService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessException;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.hamcrest.Matchers.hasItem;

/** All provider evidence is fabricated in this owned schema. No real payment or provider HTTP. */
@SpringBootTest(properties={"app.subscription.upgrades.enabled=true", "app.subscription.renewal.window-days=-1"})
@AutoConfigureMockMvc
@DirtiesContext(classMode=DirtiesContext.ClassMode.AFTER_CLASS)
class ImmediateCashUpgradeIntegrationTest {
    @MockitoSpyBean SubscriptionUpgradeProperties upgradeFlags;
    private static final AgentQuotaTestSchema SCHEMA=new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired MockMvc mvc;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentDispatchRepository dispatches;
    @Autowired PaymentSettlementService settlements;
    @Autowired PaymentRecoveryService recovery;
    @Autowired UpgradeQuoteService quotes;
    @Autowired UpgradeCheckoutService checkout;
    @Autowired UpgradeExecutionService execution;
    @Autowired SubscriptionCreditLedgerRepository credits;
    @Autowired EntitlementResolver policies;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean(name="subscriptionUpgradeClock") Clock clock;
    private UUID farm,original,target;
    private User owner;
    private Instant at,start,end;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name="cash_upgrade_"+UUID.randomUUID();
        owner=users.saveAndFlush(User.builder().username(name).email(name+"@example.test").password("fixture-only").build());
        farm=UUID.randomUUID();original=UUID.randomUUID();target=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Cash upgrade fixture')",farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",UUID.randomUUID(),farm,owner.getId());
        plan(original,10000,50,1);plan(target,20000,100,1);
        request=new ServletRequestAttributes(new MockHttpServletRequest());RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner,null,List.of()));
        buy(Operation.PURCHASE);
        at=Instant.now().truncatedTo(ChronoUnit.MICROS);
        start=at.minus(Duration.ofDays(15));end=at.plus(Duration.ofDays(15));
        // Synthetic already-paid 30-day coverage gives an independent, exact 50% monetary fixture.
        jdbc.update("UPDATE farm_subscriptions SET started_at=?,expires_at=? WHERE farm_id=?",Timestamp.from(start),Timestamp.from(end),farm);
        jdbc.update("UPDATE farm_entitlement_terms SET effective_at=?,expires_at=? WHERE farm_id=?",Timestamp.from(start),Timestamp.from(end),farm);
        when(clock.instant()).thenReturn(at);
    }

    @AfterEach void clear() { SecurityContextHolder.clearContext();RequestContextHolder.resetRequestAttributes();request.requestCompleted(); }

    @Test void verifiedCashAppliesFrozenDifferenceAndCompensatesDelayExactlyOnce() {
        var quote=quote(target);
        assertThat(quote.cashDueVnd()).isEqualTo(5000);
        var payment=fund(quote,null);
        assertUnchanged();
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(policies.resolve(farm,at.plusSeconds(600)).planId()).isEqualTo(target);
        assertThat(policies.resolve(farm,at.minusSeconds(1)).planId()).isEqualTo(original);
        assertThat(value("cash_paid_vnd")).isEqualTo(5000);
        assertThat(value("credit_charged_vnd")).isEqualTo(5000);
        assertThat(value("delay_credit_vnd")).isEqualTo(3);
        assertThat(value("recognized_service_vnd")).isEqualTo(9995);
        assertThat(balance()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM subscription_upgrade_applications WHERE farm_id=?",Timestamp.class,farm).toInstant()).isEqualTo(end);
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(balance()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM email_outbox WHERE idempotency_key=?",Integer.class,"payment-settlement:"+payment.settlementId())).isEqualTo(1);
    }

    @Test void cashReceiptCannotBeReplayedThroughCreditOnlyAcceptance() {
        var quote=quote(target);var payment=fund(quote,null);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");

        assertThatThrownBy(() -> execution.acceptCredits(farm,quote.id())).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(value("cash_paid_vnd")).isEqualTo(5000);
    }

    @Test void httpOwnerReadsCashReceiptWithoutUsingCreditAcceptance() throws Exception {
        var quote=quote(target);var payment=fund(quote,null);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+tokens.generateToken(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.quoteId").value(quote.id().toString()))
                .andExpect(jsonPath("$.data.farmId").value(farm.toString()))
                .andExpect(jsonPath("$.data.fundingKind").value("CASH"))
                .andExpect(jsonPath("$.data.cashPaidVnd").value(5000))
                .andExpect(jsonPath("$.data.creditChargedVnd").value(5000))
                .andExpect(jsonPath("$.data.state").value("APPLIED"));
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
    }

    @Test void httpOwnerReadsCreditReceiptWithoutReExecutingAcceptance() throws Exception {
        fundExistingCredit(6000);
        var quote=quote(target);
        assertThat(execution.acceptCredits(farm,quote.id()).cashPaidVnd()).isZero();
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+tokens.generateToken(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.fundingKind").value("CREDIT"))
                .andExpect(jsonPath("$.data.cashPaidVnd").value(0))
                .andExpect(jsonPath("$.data.creditBalanceVnd").value(1000));
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(balance()).isEqualTo(1000);
    }

    @Test void httpApplicationIsUnavailableUntilSettlementActuallyApplies() throws Exception {
        var quote=quote(target);
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+tokens.generateToken(owner)))
                .andExpect(status().isConflict());
        assertUnchanged();
    }

    @Test void httpReceiptRejectsWorkerForeignFarmAndMismatchedSelector() throws Exception {
        var quote=quote(target);var payment=fund(quote,null);
        when(clock.instant()).thenReturn(at.plusSeconds(600));settlements.apply(payment.eventId());
        String token=tokens.generateToken(owner);
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+token).header("X-Farm-Id",UUID.randomUUID()))
                .andExpect(status().isBadRequest());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",farm,owner.getId());
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+token))
                .andExpect(status().isForbidden());
        UUID foreign=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign receipt fixture')",foreign);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",UUID.randomUUID(),foreign,owner.getId());
        mvc.perform(get(applicationPath(foreign,quote.id())).header("Authorization","Bearer "+token))
                .andExpect(status().isConflict());
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
    }

    @Test void httpReceiptRequiresFreshApplicationAuthentication() throws Exception {
        var quote=quote(target);var payment=fund(quote,null);
        when(clock.instant()).thenReturn(at.plusSeconds(600));settlements.apply(payment.eventId());
        String token=tokens.generateToken(owner);
        mvc.perform(get(applicationPath(farm,quote.id()))).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?",owner.getId());
        mvc.perform(get(applicationPath(farm,quote.id())).header("Authorization","Bearer "+token))
                .andExpect(status().isUnauthorized());
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
    }

    private String applicationPath(UUID selectedFarm,UUID quote) {
        return "/farms/"+selectedFarm+"/subscription/upgrade-quotes/"+quote+"/application";
    }

    @Test void timelyPaymentIsNotLateJustBecauseTheSettlementWorkerRunsAfterTheDeadline() {
        var quote=quote(target);var payment=fund(quote,null);
        when(clock.instant()).thenReturn(at.plus(Duration.ofDays(1)));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(value("delay_credit_vnd")).isEqualTo(334);
        assertThat(value("recognized_service_vnd")).isEqualTo(9333);
        assertThat(balance()).isEqualTo(334);
    }

    @Test void prepaidNewTermRetainsItsFullDurationDespiteSettlementDelay() {
        buy(Operation.RENEW);
        UUID longer=UUID.randomUUID();plan(longer,40000,200,2);
        var quote=quote(longer);
        assertThat(quote.mode()).isEqualTo(UpgradeQuoteDto.Mode.NEW_TERM);
        assertThat(quote.generatedCreditVnd()).isEqualTo(15000);
        assertThat(quote.cashDueVnd()).isEqualTo(25000);
        var payment=fund(quote,null);Instant applied=at.plus(Duration.ofDays(2));when(clock.instant()).thenReturn(applied);
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(value("recognized_service_vnd")).isEqualTo(40000);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM subscription_upgrade_applications WHERE farm_id=?",Timestamp.class,farm).toInstant())
                .isEqualTo(applied.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).plusMonths(2).toInstant());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings={"bad-time","2026-11-10 05:00:00","2026-02-30T05:00:00Z"})
    void unprovenPaymentTimeKeepsTheFundsForReconciliation(String raw) {
        var quote=quote(target);var payment=fund(quote,raw==null?"<missing>":raw);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertUnchanged();
        assertThat(balance()).isZero();
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM subscription_payment_settlements WHERE id=?",Long.class,payment.settlementId())).isEqualTo(5000);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_upgrade_quotes WHERE id=?",String.class,quote.id())).isEqualTo("REQUIRES_RECONCILIATION");
    }

    @Test void paymentAtTheDeadlineDoesNotGrantRightsOrDisappear() {
        var quote=quote(target);var payment=fund(quote,quote.paymentDeadline().toString());
        jdbc.update("UPDATE subscription_payment_events SET received_at=? WHERE id=?",Timestamp.from(quote.paymentDeadline().plusSeconds(1)),payment.eventId());
        when(clock.instant()).thenReturn(quote.paymentDeadline().plusSeconds(60));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertUnchanged();
        assertThat(balance()).isZero();
    }

    @Test void changedPurchasedCoverageAfterPaymentRequiresReconciliationWithoutMintingCredit() {
        var quote=quote(target);var payment=fund(quote,null);
        jdbc.update("UPDATE farm_entitlement_terms SET expires_at=expires_at+INTERVAL '1 second' WHERE farm_id=?",farm);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertUnchanged();assertThat(balance()).isZero();
    }

    @Test void creditInclusiveCashUpgradeBecomesReliableMonetaryBasisForTheNextUpgrade() {
        UUID historical=UUID.randomUUID();
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin) VALUES (?,?,?,CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '30 days','LEGACY_COMPAT')",historical,farm,original);
        new TransactionTemplate(transactions).execute(status -> credits.credit(farm,"fixture-fund","b".repeat(64),historical,2000));
        var quote=quote(target);assertThat(quote.cashDueVnd()).isEqualTo(3000);
        var payment=fund(quote,null);when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(value("credit_charged_vnd")).isEqualTo(7000);
        UUID next=UUID.randomUUID();plan(next,40000,200,1);
        var nextQuote=quote(next);
        assertThat(nextQuote.generatedCreditVnd()).isEqualTo(9995);
        assertThat(nextQuote.targetCostVnd()).isEqualTo(19991);
        assertThat(nextQuote.existingCreditReservedVnd()).isEqualTo(3);
        assertThat(nextQuote.cashDueVnd()).isEqualTo(9993);
    }

    @Test void simultaneousSettlementWorkersPublishOneApplicationAndReceipt() throws Exception {
        var payment=fund(quote(target),null);when(clock.instant()).thenReturn(at.plusSeconds(600));
        try (var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(() -> settlements.apply(payment.eventId()));
            var second=executor.submit(() -> settlements.apply(payment.eventId()));
            assertThat(first.get(20,TimeUnit.SECONDS).state()).isEqualTo("APPLIED");
            assertThat(second.get(20,TimeUnit.SECONDS).state()).isEqualTo("APPLIED");
        }
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);assertThat(balance()).isEqualTo(3);
    }

    @Test void transactionRollbackKeepsVerifiedMoneyButRevertsCreditAndEntitlementChanges() {
        var payment=fund(quote(target),null);when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            settlements.apply(payment.eventId());throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture rollback");
        assertUnchanged();assertThat(balance()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",String.class,payment.settlementId())).isEqualTo("VERIFIED_PENDING_APPLY");
    }

    @Test void aPaidUpgradeThatWaitsBeyondItsFixedEndCannotCommitExpiredRights() throws Exception {
        var quote=quote(target);var payment=fund(quote,null);when(clock.instant()).thenReturn(at.plusSeconds(600));
        try (var blocker=jdbc.getDataSource().getConnection();var executor=Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);int pid;
            try (var statement=blocker.createStatement();var rows=statement.executeQuery("SELECT pg_backend_pid()")) {
                assertThat(rows.next()).isTrue();pid=rows.getInt(1);
            }
            UUID actor=jdbc.queryForObject("SELECT actor_id FROM subscription_upgrade_quotes WHERE id=?",UUID.class,quote.id());
            try (var statement=blocker.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                statement.setObject(1,actor);try (var rows=statement.executeQuery()) { assertThat(rows.next()).isTrue(); }
            }
            var worker=executor.submit(() -> {
                try { return (Object)settlements.apply(payment.eventId()); }
                catch (RuntimeException failure) { return failure; }
            });
            try {
                assertThat(awaitApplicationWriter(pid,worker)).isTrue();
                when(clock.instant()).thenReturn(end);blocker.commit();
            } finally { blocker.rollback(); }
            assertThat(worker.get(15,TimeUnit.SECONDS)).isInstanceOfSatisfying(AppException.class,
                    failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        }
        assertUnchanged();assertThat(balance()).isZero();
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
    }

    @Test void duplicateWebhookCannotReplaceTheOriginalTimeProofOrChargeAgain() {
        var quote=quote(target);var payment=fund(quote,null);when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        var replay=jdbc.queryForObject("SELECT * FROM subscription_payment_events WHERE id=?",(row,n) -> new VerifiedPaymentEvent(
                row.getLong("provider_order_code"),row.getLong("amount"),row.getString("currency"),row.getString("payment_link_id"),
                row.getString("provider_reference"),row.getString("provider_code"),row.getBoolean("provider_success"),
                quote.paymentDeadline().plusSeconds(1).toString(),"different-fixture-hash"),payment.eventId());
        String proof=jdbc.queryForObject("SELECT provider_raw_time FROM subscription_upgrade_applications WHERE farm_id=?",String.class,farm);
        assertThat(settlements.accept("cash-upgrade-test",replay).eventId()).isEqualTo(payment.eventId());
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT provider_raw_time FROM subscription_upgrade_applications WHERE farm_id=?",String.class,farm)).isEqualTo(proof);
        assertThat(value("cash_paid_vnd")).isEqualTo(5000);assertThat(balance()).isEqualTo(3);
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_upgrade_applications SET provider_paid_at=provider_paid_at+INTERVAL '1 second' WHERE farm_id=?",farm))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test void aStoppedFarmKeepsItsPaymentAndQuoteInReconciliation() {
        var quote=quote(target);var payment=fund(quote,null);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?",farm);
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertUnchanged();assertThat(balance()).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_upgrade_quotes WHERE id=?",String.class,quote.id())).isEqualTo("REQUIRES_RECONCILIATION");
    }

    @Test void signedTimeAfterRecoveryObservationCanFundTheOriginalSettlementWithoutReplacingItsEvent() {
        var payment=fund(quote(target),"<missing>");
        var webhook=timeWebhook(payment,observedTime(payment));
        assertThat(settlements.accept("cash-upgrade-test",webhook).eventId()).isEqualTo(payment.eventId());
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(jdbc.queryForObject("SELECT transaction_date_time FROM subscription_payment_events WHERE id=?",String.class,payment.eventId())).isNull();
        assertThat(count("subscription_upgrade_time_evidence")).isEqualTo(1);
        assertThat(value("cash_paid_vnd")).isEqualTo(5000);assertThat(balance()).isEqualTo(3);
    }

    @Test void freshSignedTimeResumesOnlyTimeUnprovenWorkAndFencesItsOldRecoveryClaim() {
        var payment=fund(quote(target),"<missing>");
        var candidate=new Candidate(Kind.SETTLEMENT,farm,payment.orderId(),payment.eventId());
        var old=recovery.claim(candidate).orElseThrow();
        assertThat(recovery.settle(old)).isTrue();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",String.class,payment.settlementId())).isEqualTo("REQUIRES_RECONCILIATION");
        settlements.accept("cash-upgrade-test",timeWebhook(payment,observedTime(payment)));
        assertThat(recovery.settle(old)).isFalse();
        var fresh=recovery.claim(candidate).orElseThrow();
        assertThat(fresh.token()).isNotEqualTo(old.token());
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(recovery.settle(fresh)).isTrue();
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(balance()).isEqualTo(3);
    }

    @Test void aLaterTimestampCannotLaunderAnOriginalLatePayment() {
        var quote=quote(target);var payment=fund(quote,quote.paymentDeadline().toString());
        jdbc.update("UPDATE subscription_payment_events SET received_at=? WHERE id=?",Timestamp.from(quote.paymentDeadline().plusSeconds(1)),payment.eventId());
        when(clock.instant()).thenReturn(quote.paymentDeadline().plusSeconds(60));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        settlements.accept("cash-upgrade-test",timeWebhook(payment,at.plusSeconds(1).toString()));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(count("subscription_upgrade_time_evidence")).isZero();assertUnchanged();
    }

    @Test void supplementalTimeIsAppendOnlyAndReplayCannotResetANewWorkerLease() {
        var payment=fund(quote(target),"<missing>");
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        var webhook=timeWebhook(payment,observedTime(payment));settlements.accept("cash-upgrade-test",webhook);
        var candidate=new Candidate(Kind.SETTLEMENT,farm,payment.orderId(),payment.eventId());
        var claim=recovery.claim(candidate).orElseThrow();
        settlements.accept("cash-upgrade-test",webhook);
        assertThat(jdbc.queryForObject("SELECT lease_token FROM subscription_payment_recovery WHERE subscription_order_id=? AND kind='SETTLEMENT'",UUID.class,payment.orderId())).isEqualTo(claim.token());
        assertThat(count("subscription_upgrade_time_evidence")).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_upgrade_time_evidence SET raw_time=? WHERE payment_event_id=?",at.toString(),payment.eventId()))
                .isInstanceOf(DataIntegrityViolationException.class);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(recovery.settle(claim)).isTrue();
    }

    @Test void supplementalTimeAndResumptionRollBackTogether() {
        var payment=fund(quote(target),"<missing>");
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        var webhook=timeWebhook(payment,observedTime(payment));
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            settlements.accept("cash-upgrade-test",webhook);throw new IllegalStateException("supplement rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("supplement rollback");
        assertThat(count("subscription_upgrade_time_evidence")).isZero();
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?",String.class,payment.settlementId())).isEqualTo("REQUIRES_RECONCILIATION");
        assertUnchanged();
    }

    @Test void switchOffPausesVerifiedCashWithoutParkingItAndReenableResumes() {
        var quote = quote(target);
        var paid = fund(quote, null);
        var candidate = new Candidate(Kind.SETTLEMENT, farm, paid.orderId(), paid.eventId());
        doReturn(false).when(upgradeFlags).enabled();
        assertThat(recovery.candidates(Kind.SETTLEMENT)).doesNotContain(candidate);
        assertThat(recovery.claim(candidate)).isEmpty();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("VERIFIED_PENDING_APPLY");
        assertThat(quotes.get(farm, quote.id()).status()).isEqualTo("CHECKOUT");
        assertUnchanged();
        doReturn(true).when(upgradeFlags).enabled();
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(recovery.settle(recovery.claim(candidate).orElseThrow())).isTrue();
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("APPLIED");
    }

    @Test void malformedSignedTimeDoesNotOccupyTheAdmissibleProofSlot() {
        var paid = fund(quote(target), "<missing>");
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        settlements.accept("cash-upgrade-test", timeWebhook(paid, "not-a-provider-timestamp"));
        assertThat(count("subscription_upgrade_time_evidence")).isZero();
        settlements.accept("cash-upgrade-test", timeWebhook(paid, observedTime(paid)));
        assertThat(count("subscription_upgrade_time_evidence")).isEqualTo(1);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("APPLIED");
    }

    @Test void validProofArrivingWhileUpgradesAreOffIsUsableAfterReenableWithoutAnotherWebhook() {
        var paid = fund(quote(target), "<missing>");
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        doReturn(false).when(upgradeFlags).enabled();
        settlements.accept("cash-upgrade-test", timeWebhook(paid, observedTime(paid)));
        assertThat(recovery.claim(new Candidate(Kind.SETTLEMENT, farm, paid.orderId(), paid.eventId()))).isEmpty();
        assertUnchanged();
        doReturn(true).when(upgradeFlags).enabled();
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(paid.eventId()).state()).isEqualTo("APPLIED");
    }

    @Test void distinctVerifiedTransfersDoNotShareASettlement() {
        var quote = quote(target);
        var ticket = pendingCheckout(quote);
        var initial = transfer(ticket, "first-" + UUID.randomUUID());
        var additional = transfer(ticket, "second-" + UUID.randomUUID());
        var first = settlements.accept(ticket.channel(), initial);
        var second = settlements.accept(ticket.channel(), additional);
        assertThat(first.state()).isEqualTo("VERIFIED");
        assertThat(second.eventId()).isNotEqualTo(first.eventId());
        assertThat(second.orderId()).isEqualTo(first.orderId());
        assertThat(second.settlementId()).isNull();
        assertThat(second.state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(settlements.accept(ticket.channel(), additional)).isEqualTo(second);
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(first.eventId()).state()).isEqualTo("APPLIED");
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
    }

    @Test void additionalVerifiedFundsAreVisibleOnlyToACurrentPlatformOperator() throws Exception {
        var ticket = pendingCheckout(quote(target));
        settlements.accept(ticket.channel(), transfer(ticket, "first-" + UUID.randomUUID()));
        var extra = settlements.accept(ticket.channel(), transfer(ticket, "extra-" + UUID.randomUUID()));
        String path = "/admin/payments/recovery/events";
        mvc.perform(get(path).header("Authorization", "Bearer " + tokens.generateToken(owner))).andExpect(status().isForbidden());
        var admin = users.saveAndFlush(User.builder().username("operator_" + UUID.randomUUID()).password("fixture-only")
                .emailVerified(true).platformRole(PlatformRole.SUPER_ADMIN).build());
        String token = tokens.generateToken(admin);
        mvc.perform(get(path).param("limit", "100").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[*].eventId", hasItem(extra.eventId().toString())));
        mvc.perform(get(path).param("limit", "0").header("Authorization", "Bearer " + token)).andExpect(status().isBadRequest());
        jdbc.update("UPDATE users SET platform_role=null WHERE id=?", admin.getId());
        mvc.perform(get(path).header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test void aVerifiedFullPaymentWaitingOnFarmDoesNotDeadlockAnUnpaidClosure() throws Exception {
        var quote = quote(target);
        var ticket = pendingCheckout(quote);
        var evidence = transfer(ticket, "closure-race-" + UUID.randomUUID());
        AtomicReference<Future<PaymentSettlementDto>> writer = new AtomicReference<>();
        try (var executor = Executors.newSingleThreadExecutor()) {
            new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE", UUID.class, farm);
                int blockingPid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                writer.set(executor.submit(() -> settlements.accept(ticket.channel(), evidence)));
                assertThat(awaitBlockedWriter(blockingPid, writer.get())).isTrue();
                dispatches.recordObservation(ticket, unpaid(ticket, "CANCELLED"));
                checkout.releaseResolved(farm, ticket.orderId());
            });
            var result = writer.get().get(20, TimeUnit.SECONDS);
            assertThat(result.state()).isEqualTo("VERIFIED");
            assertThat(result.settlementId()).isNotNull();
            assertThat(settlements.apply(result.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        }
        assertThat(count("subscription_upgrade_checkout_closures")).isEqualTo(1);
        assertUnchanged();
    }

    private boolean awaitBlockedWriter(int blockingPid, Future<?> writer) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline && !writer.isDone()) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                      AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid)))
                    """, Boolean.class, blockingPid))) return true;
            try { Thread.sleep(15); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while waiting for the fixture payment writer", interrupted);
            }
        }
        return false;
    }

    private VerifiedPaymentEvent transfer(Ticket ticket, String reference) {
        return new VerifiedPaymentEvent(ticket.request().orderCode(), ticket.request().amount(), "VND",
                ticket.link().paymentLinkId(), reference, "00", true, Instant.now().toString(), "fixture-" + reference);
    }

    @Test void simultaneousSupplementalWebhooksCreateOneProofAndOneApplication() throws Exception {
        var payment=fund(quote(target),"<missing>");
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        var first=timeWebhook(payment,observedTime(payment));var second=timeWebhook(payment,observedTime(payment));
        try (var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(() -> settlements.accept("cash-upgrade-test",first));
            var b=executor.submit(() -> settlements.accept("cash-upgrade-test",second));
            assertThat(a.get(20,TimeUnit.SECONDS).eventId()).isEqualTo(payment.eventId());
            assertThat(b.get(20,TimeUnit.SECONDS).eventId()).isEqualTo(payment.eventId());
        }
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
        assertThat(count("subscription_upgrade_time_evidence")).isEqualTo(1);
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings={"CANCELLED","EXPIRED","FAILED"})
    void providerTerminalWithoutFundsClosesQuoteAndReleasesOnlyExistingHold(String status) {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);
        assertThat(quote.cashDueVnd()).isEqualTo(4000);
        assertThat(reserved()).isEqualTo(1000);

        dispatch.recordObservation(ticket,unpaid(ticket,status));

        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CANCELLED");
        assertThat(reserved()).isZero();assertThat(balance()).isEqualTo(1000);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?",String.class,quote.id())).isEqualTo("RELEASED");
        assertThat(count("subscription_upgrade_checkout_closures")).isEqualTo(1);
        assertUnchanged();
        assertThat(quote(target).id()).isNotEqualTo(quote.id());
    }

    @Test void recoveryClosesProvenUnpaidCheckoutButRetainsBoundedLatePaymentChecks() {
        var quote=quote(target);var ticket=pendingCheckout(quote);
        jdbc.update("UPDATE subscription_orders SET dispatched_at=now()-interval '10 minutes' WHERE id=?",ticket.orderId());
        var candidate=new Candidate(Kind.RECONCILIATION,farm,ticket.orderId(),null);
        var claim=recovery.claim(candidate).orElseThrow();

        assertThat(recovery.observed(claim,unpaid(ticket,"EXPIRED"),null)).isTrue();

        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("SELECT state FROM subscription_payment_recovery WHERE subscription_order_id=? AND kind='RECONCILIATION'",String.class,ticket.orderId())).isEqualTo("READY");
        assertThat(count("subscription_upgrade_checkout_closures")).isEqualTo(1);
        assertUnchanged();
    }

    @Test void staleRecoveryLeaseCannotCloseCheckoutAfterAReplacementClaim() {
        var quote=quote(target);var ticket=pendingCheckout(quote);
        jdbc.update("UPDATE subscription_orders SET dispatched_at=now()-interval '10 minutes' WHERE id=?",ticket.orderId());
        var candidate=new Candidate(Kind.RECONCILIATION,farm,ticket.orderId(),null);
        var old=recovery.claim(candidate).orElseThrow();
        jdbc.update("UPDATE subscription_payment_recovery SET lease_until=now()-interval '1 second',next_attempt_at=now()-interval '1 second' WHERE subscription_order_id=?",ticket.orderId());
        jdbc.update("UPDATE subscription_orders SET reconciliation_checked_at=now()-interval '10 minutes' WHERE id=?",ticket.orderId());
        var current=recovery.claim(candidate).orElseThrow();

        assertThat(recovery.observed(old,unpaid(ticket,"CANCELLED"),null)).isFalse();
        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
        assertThat(count("subscription_upgrade_checkout_closures")).isZero();
        assertThat(recovery.observed(current,unpaid(ticket,"CANCELLED"),null)).isTrue();
        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CANCELLED");
    }

    @Test void ambiguousPartialOrInconsistentObservationCannotReleaseExistingCredit() {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);
        long amount=ticket.request().amount();String link=ticket.link().paymentLinkId();
        for (var observation:List.of(
                unpaid(ticket,"PENDING"),unpaid(ticket,"PROCESSING"),
                new Observation(ticket.request().orderCode(),amount,link,"CANCELLED",1,amount-1),
                new Observation(ticket.request().orderCode(),amount,link,"EXPIRED",0,0),
                new Observation(ticket.request().orderCode(),amount,link,"FAILED",0,amount+1))) {
            dispatch.recordObservation(ticket,observation);
            assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
            assertThat(reserved()).isEqualTo(1000);
        }
        assertThat(count("subscription_upgrade_checkout_closures")).isZero();assertUnchanged();
    }

    @Test void verifiedPaymentWinsOverAContradictoryUnpaidProviderObservation() {
        var quote=quote(target);var payment=fund(quote,null);
        var ticket=dispatches.read(farm,payment.orderId());
        dispatch.recordObservation(ticket,unpaid(ticket,"CANCELLED"));

        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
        assertThat(count("subscription_upgrade_checkout_closures")).isZero();
        when(clock.instant()).thenReturn(at.plusSeconds(600));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
    }

    @Test void paymentEvidenceCommittedDuringOrderLockWaitPreventsRelease() throws Exception {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);
        try (var executor=Executors.newSingleThreadExecutor()) {
            var pending=new TransactionTemplate(transactions).execute(status -> {
                int blocker=jdbc.queryForObject("SELECT pg_backend_pid()",Integer.class);
                // This writer now follows the same FARM -> ORDER order as real webhook ingestion.
                jdbc.queryForObject("SELECT id FROM farms WHERE id=? FOR UPDATE",UUID.class,farm);
                jdbc.queryForObject("SELECT id FROM subscription_orders WHERE id=? FOR KEY SHARE",UUID.class,ticket.orderId());
                var worker=executor.submit(() -> dispatch.recordObservation(ticket,unpaid(ticket,"CANCELLED")));
                try { assertThat(awaitCheckoutLock(blocker,worker)).as("completion must wait on the actual farm/checkout aggregate lock").isTrue(); }
                catch (Exception failure) { throw new IllegalStateException(failure); }
                String reference="partial-"+UUID.randomUUID();
                // A real verified provider response with a mismatched amount is retained as REJECTED evidence,
                // without a settlement row/farm FK. It still rules out treating this intent as proven unpaid.
                var result=settlements.accept(ticket.channel(),new VerifiedPaymentEvent(ticket.request().orderCode(),
                        ticket.request().amount()-1,"VND",ticket.link().paymentLinkId(),reference,"00",true,
                        Instant.now().toString(),"fixture-"+reference));
                assertThat(result.state()).isEqualTo("REJECTED");
                return worker;
            });
            pending.get(20,TimeUnit.SECONDS);
        }
        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
        assertThat(reserved()).isEqualTo(1000);assertThat(balance()).isEqualTo(1000);
        assertThat(count("subscription_upgrade_checkout_closures")).isZero();assertUnchanged();
    }

    private boolean awaitCheckoutLock(int pid,Future<?> worker) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime()<deadline && !worker.isDone()) {
            // This polling connection is inside the blocker transaction; do not reuse its first activity snapshot.
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                      AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid))
                      AND (query ILIKE '%FROM subscription_upgrade_quotes q%' OR query ILIKE '%UPDATE subscription_orders%'
                        OR query ILIKE '%SELECT id FROM farms WHERE id=%'))
                    """,Boolean.class,pid))) return true;
            Thread.sleep(10);
        }
        return false;
    }

    @Test void paymentAfterProvenUnpaidClosureIsRetainedForReconciliationNotRecharged() {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);
        dispatch.recordObservation(ticket,unpaid(ticket,"CANCELLED"));
        String reference="after-closure-"+UUID.randomUUID();
        var payment=settlements.accept(ticket.channel(),new VerifiedPaymentEvent(ticket.request().orderCode(),
                ticket.request().amount(),"VND",ticket.link().paymentLinkId(),reference,"00",true,Instant.now().toString(),"fixture-"+reference));

        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("REQUIRES_RECONCILIATION");
        assertThat(reserved()).isZero();assertThat(balance()).isEqualTo(1000);
        assertThat(count("subscription_upgrade_checkout_closures")).isEqualTo(1);assertUnchanged();
    }

    @Test void concurrentClosureAndReplayReleaseOnceAndKeepImmutableProof() throws Exception {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);var observation=unpaid(ticket,"CANCELLED");
        try (var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(() -> dispatch.recordObservation(ticket,observation));
            var second=executor.submit(() -> dispatch.recordObservation(ticket,observation));
            first.get(20,TimeUnit.SECONDS);second.get(20,TimeUnit.SECONDS);
        }
        dispatch.recordObservation(ticket,unpaid(ticket,"EXPIRED"));
        assertThat(reserved()).isZero();assertThat(balance()).isEqualTo(1000);
        assertThat(count("subscription_upgrade_checkout_closures")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT provider_status FROM subscription_upgrade_checkout_closures WHERE quote_id=?",String.class,quote.id())).isEqualTo("CANCELLED");
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_upgrade_checkout_closures SET provider_status='FAILED' WHERE quote_id=?",quote.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM subscription_upgrade_checkout_closures WHERE quote_id=?",quote.id()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertUnchanged();
    }

    @Test void releaseFailureRollsBackProviderObservationClosureAndCreditTogether() {
        fundExistingCredit(1000);
        var quote=quote(target);var ticket=pendingCheckout(quote);
        jdbc.execute("""
                CREATE FUNCTION fixture_reject_upgrade_release() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN
                    IF NEW.reserved_vnd<OLD.reserved_vnd THEN RAISE EXCEPTION 'fixture release failure'; END IF;
                    RETURN NEW;
                END; $$
                """);
        jdbc.execute("CREATE TRIGGER fixture_reject_upgrade_release BEFORE UPDATE ON subscription_credit_accounts FOR EACH ROW EXECUTE FUNCTION fixture_reject_upgrade_release()");
        try {
            assertThatThrownBy(() -> dispatch.recordObservation(ticket,unpaid(ticket,"CANCELLED"))).isInstanceOf(DataAccessException.class);
        } finally {
            jdbc.execute("DROP TRIGGER fixture_reject_upgrade_release ON subscription_credit_accounts");
            jdbc.execute("DROP FUNCTION fixture_reject_upgrade_release()");
        }
        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
        assertThat(reserved()).isEqualTo(1000);assertThat(balance()).isEqualTo(1000);
        assertThat(dispatches.read(farm,ticket.orderId()).observation()).isNull();
        assertThat(count("subscription_upgrade_checkout_closures")).isZero();assertUnchanged();
    }

    private Ticket pendingCheckout(UpgradeQuoteDto quote) {
        var order=checkout.prepare(farm,quote.id());
        var ticket=dispatch.begin(farm,order.id(),"cash-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return"));
        return dispatch.complete(ticket,new PaymentLink(ticket.request().orderCode(),ticket.request().amount(),"closure-"+UUID.randomUUID(),
                URI.create("https://pay.payos.vn/web/fixture"),"fixture-qr"));
    }

    private Observation unpaid(Ticket ticket,String status) {
        return new Observation(ticket.request().orderCode(),ticket.request().amount(),ticket.link().paymentLinkId(),status,0,ticket.request().amount());
    }

    private long reserved() {
        return jdbc.queryForObject("SELECT reserved_vnd FROM subscription_credit_accounts WHERE farm_id=?",Long.class,farm);
    }

    private void fundExistingCredit(long amount) {
        UUID historical=UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '30 days','LEGACY_COMPAT')
                """,historical,farm,original);
        new TransactionTemplate(transactions).execute(status -> credits.credit(farm,"fixture-existing-credit","c".repeat(64),historical,amount));
    }

    private String observedTime(PaymentSettlementDto payment) {
        return jdbc.queryForObject("SELECT received_at FROM subscription_payment_events WHERE id=?",Timestamp.class,payment.eventId()).toInstant().toString();
    }

    private VerifiedPaymentEvent timeWebhook(PaymentSettlementDto payment,String time) {
        return jdbc.queryForObject("SELECT * FROM subscription_payment_events WHERE id=?",(row,n) -> new VerifiedPaymentEvent(
                row.getLong("provider_order_code"),row.getLong("amount"),row.getString("currency"),row.getString("payment_link_id"),
                row.getString("provider_reference"),row.getString("provider_code"),row.getBoolean("provider_success"),time,
                "signed-time-"+UUID.randomUUID()),payment.eventId());
    }

    private boolean awaitApplicationWriter(int pid,Future<?> worker) throws Exception {
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime()<deadline && !worker.isDone()) {
            if (Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                    SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                      AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid))
                      AND query ILIKE '%INSERT INTO subscription_upgrade_applications%')
                    """,Boolean.class,pid))) return true;
            Thread.sleep(10);
        }
        return false;
    }

    private UpgradeQuoteDto quote(UUID plan) { return quotes.prepare(farm,UUID.randomUUID().toString(),new UpgradeQuoteRequest(plan,0L)); }
    private PaymentSettlementDto fund(UpgradeQuoteDto quote,String raw) {
        var order=checkout.prepare(farm,quote.id());
        var ticket=dispatch.begin(farm,order.id(),"cash-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return"));
        String reference="cash-"+UUID.randomUUID();
        dispatch.complete(ticket,new PaymentLink(ticket.request().orderCode(),quote.cashDueVnd(),reference,URI.create("https://pay.payos.vn/web/fixture"),"fixture-qr"));
        String time="<missing>".equals(raw)?null:raw==null?Instant.now().toString():raw;
        return settlements.accept("cash-upgrade-test",new VerifiedPaymentEvent(ticket.request().orderCode(),quote.cashDueVnd(),"VND",reference,reference,"00",true,time,"fixture-"+reference));
    }
    private void buy(Operation operation) {
        UUID order=orders.prepare(farm,UUID.randomUUID().toString(),new PrepareSubscriptionOrderRequest(original,0L,operation)).id();
        var ticket=dispatch.begin(farm,order,"cash-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return"));
        String reference="initial-"+UUID.randomUUID();
        dispatch.complete(ticket,new PaymentLink(ticket.request().orderCode(),10000,reference,URI.create("https://pay.payos.vn/web/fixture"),"fixture-qr"));
        var payment=settlements.accept("cash-upgrade-test",new VerifiedPaymentEvent(ticket.request().orderCode(),10000,"VND",reference,reference,"00",true,Instant.now().toString(),"fixture-"+reference));
        assertThat(settlements.apply(payment.eventId()).state()).isEqualTo("APPLIED");
    }
    private void plan(UUID id,int amount,int cattle,int months) {
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Cash execution fixture',?,'VND',?,'ACTIVE')",id,"CASH_"+id,amount,months);
        EntitlementTestFixtures.configure(jdbc,id);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,activeCattle}',to_jsonb(?::integer)) WHERE id=?",cattle,id);
    }
    private int count(String table) { return jdbc.queryForObject("SELECT count(*) FROM "+table+" WHERE farm_id=?",Integer.class,farm); }
    private long value(String column) { return jdbc.queryForObject("SELECT "+column+" FROM subscription_upgrade_applications WHERE farm_id=?",Long.class,farm); }
    private long balance() { return jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?",Long.class,farm); }
    private void assertUnchanged() {
        assertThat(count("subscription_upgrade_applications")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE farm_id=? AND converted_at IS NOT NULL",Integer.class,farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",UUID.class,farm)).isEqualTo(original);
    }
}
