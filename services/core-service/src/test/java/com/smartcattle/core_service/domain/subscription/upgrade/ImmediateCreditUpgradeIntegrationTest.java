package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.testsupport.database.FreshPgActivity;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.PaymentLink;
import com.smartcattle.core_service.domain.subscription.dto.PaymentProviderDtos.VerifiedPaymentEvent;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest;
import com.smartcattle.core_service.domain.subscription.dto.PrepareSubscriptionOrderRequest.Operation;
import com.smartcattle.core_service.domain.subscription.dto.SubscriptionCancellationRequest;
import com.smartcattle.core_service.domain.subscription.entitlement.EntitlementResolver;
import com.smartcattle.core_service.domain.subscription.entitlement.LegacyEntitlementReviewRepository;
import com.smartcattle.core_service.domain.subscription.service.PaymentDispatchService;
import com.smartcattle.core_service.domain.subscription.service.PaymentSettlementService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionOrderService;
import com.smartcattle.core_service.domain.subscription.service.SubscriptionCancellationService;
import com.smartcattle.core_service.testsupport.database.AgentQuotaTestSchema;
import com.smartcattle.core_service.testsupport.subscription.EntitlementTestFixtures;
import java.net.URI;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = {"app.subscription.upgrades.enabled=true", "app.subscription.renewal.window-days=-1"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ImmediateCreditUpgradeIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void drop(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService tokens;
    @Autowired MockMvc mvc;
    @Autowired SubscriptionOrderService orders;
    @Autowired SubscriptionCancellationService cancellations;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired UpgradeQuoteService quotes;
    @Autowired UpgradeExecutionService execution;
    @Autowired UpgradeCheckoutService upgradeCheckout;
    @Autowired SubscriptionCreditLedgerRepository credits;
    @Autowired EntitlementResolver policies;
    @Autowired LegacyEntitlementReviewRepository coverage;
    @Autowired PlatformTransactionManager transactions;
    @MockitoBean(name = "subscriptionUpgradeClock") Clock clock;
    private UUID farm, originalPlan, targetPlan;
    private User owner;
    private Instant originalStart, originalEnd, now;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name = "credit_upgrade_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID(); originalPlan = UUID.randomUUID(); targetPlan = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Credit upgrade fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')", UUID.randomUUID(), farm, owner.getId());
        plan(originalPlan, 10000, 50); plan(targetPlan, 20000, 100);
        request = authenticate();
        pay(Operation.PURCHASE);
        originalStart = jdbc.queryForObject("SELECT effective_at FROM farm_entitlement_terms WHERE farm_id=?", Timestamp.class, farm).toInstant();
        originalEnd = jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE farm_id=?", Timestamp.class, farm).toInstant();
        now = originalStart.plus(Duration.between(originalStart, originalEnd).dividedBy(2)).truncatedTo(ChronoUnit.MICROS);
        when(clock.instant()).thenReturn(now);
    }

    @AfterEach void clear() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void explicitCreditAcceptanceAppliesImmediatelyWithoutFakeProviderPayment() {
        fund(10000);
        var quote = quote(targetPlan);
        assertThat(quote.cashDueVnd()).isZero();
        var result = execution.acceptCredits(farm, quote.id());
        assertThat(result.state()).isEqualTo("APPLIED");
        assertThat(result.effectiveAt()).isEqualTo(now);
        assertThat(result.expiresAt()).isEqualTo(originalEnd);
        assertThat(result.cashPaidVnd()).isZero();
        assertThat(balance()).isEqualTo(5000);
        assertThat(policies.resolve(farm, now).planId()).isEqualTo(targetPlan);
        assertThat(policies.resolve(farm, now.minusSeconds(1)).planId()).isEqualTo(originalPlan);
        assertThat(count("subscription_payment_events")).isEqualTo(1);
        assertThat(count("subscription_payment_settlements")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT operation FROM subscription_orders WHERE id=?", String.class, result.orderId())).isEqualTo("UPGRADE");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, result.orderId())).isEqualTo("CREDIT_APPLIED");
        assertThat(orders.get(farm,result.orderId()).payableVnd()).isZero();
        assertThat(orders.get(farm,result.orderId()).upgradeQuoteId()).isEqualTo(quote.id());
        assertThatThrownBy(() -> dispatch.begin(farm,result.orderId(),"credit-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return")))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT balance_vnd-reserved_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(5000);
    }

    @Test void convertingAllPrepaidCoveragePreservesSurplusAndOriginalPaidHistory() {
        pay(Operation.RENEW); pay(Operation.RENEW); pay(Operation.RENEW);
        var quote = quote(targetPlan);
        assertThat(quote.generatedCreditVnd()).isEqualTo(35000);
        var result = execution.acceptCredits(farm, quote.id());
        assertThat(result.expiresAt()).isEqualTo(now.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).plusMonths(1).toInstant());
        assertThat(balance()).isEqualTo(15000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE farm_id=? AND converted_at IS NOT NULL", Integer.class, farm)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE farm_id=? AND effective_at=?", Timestamp.class, farm, Timestamp.from(originalStart)).toInstant()).isEqualTo(originalEnd);
        assertThat(count("subscription_payment_events")).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=? AND operation<>'UPGRADE' AND settlement_applied_at IS NOT NULL", Integer.class, farm)).isEqualTo(4);
        assertThat(policies.resolve(farm, now).planId()).isEqualTo(targetPlan);
    }

    @Test void repeatedAcceptanceReturnsTheSameReceiptWithoutAnotherConversionOrCharge() {
        fund(10000);
        var quote = quote(targetPlan);
        var first = execution.acceptCredits(farm, quote.id());
        assertThat(execution.acceptCredits(farm, quote.id())).isEqualTo(first);
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(count("subscription_credit_journal")).isEqualTo(3);
        assertThat(balance()).isEqualTo(5000);
    }

    @Test void nextUpgradeUsesRecognizedCreditInclusiveValueAndOriginalPricingAnchor() {
        fund(50000);
        execution.acceptCredits(farm, quote(targetPlan).id());
        UUID next = UUID.randomUUID(); plan(next, 40000, 200);
        var quote = quote(next);
        assertThat(quote.generatedCreditVnd()).isEqualTo(10000);
        assertThat(quote.targetCostVnd()).isEqualTo(20000);
        assertThat(quote.existingCreditReservedVnd()).isEqualTo(10000);
        execution.acceptCredits(farm, quote.id());
        assertThat(policies.resolve(farm, now).planId()).isEqualTo(next);
        assertThat(balance()).isEqualTo(35000);
        assertThat(count("subscription_payment_events")).isEqualTo(1);
        Timestamp checkAt = Timestamp.from(now);
        assertThat(coverage.uncoveredPaidCoverage(checkAt,checkAt,checkAt,checkAt)).noneMatch(issue -> issue.farmId().equals(farm));
    }

    @Test void positiveCashCannotBeAcceptedAsAnInternalPayment() {
        var quote = quote(targetPlan);
        assertThat(quote.cashDueVnd()).isEqualTo(5000);
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
    }

    @Test void expiredQuoteCannotConsumeFundsOrConvertSources() {
        fund(10000);
        var quote = quote(targetPlan);
        when(clock.instant()).thenReturn(quote.paymentDeadline());
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(balance()).isEqualTo(10000);
    }

    @Test void catalogEditDoesNotRewriteAnAcceptedFrozenOffer() {
        fund(10000);
        var quote = quote(targetPlan);
        jdbc.update("UPDATE service_plans SET price=90000,version=version+1 WHERE id=?", targetPlan);
        execution.acceptCredits(farm, quote.id());
        assertThat(balance()).isEqualTo(5000);
        assertThat(policies.resolve(farm, now).snapshot().policy().limits().activeCattle()).isEqualTo(100);
    }

    @Test void newPaidCoverageAfterQuoteMakesItsSourceBasisStale() {
        fund(10000);
        var quote = quote(targetPlan);
        pay(Operation.RENEW);
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(balance()).isEqualTo(10000);
    }

    @Test void revokedWorkerForeignFarmAndStaleGlobalSessionCannotAccept() {
        fund(10000);
        var quote = quote(targetPlan);
        UUID foreign = UUID.randomUUID(); jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign fixture')", foreign);
        assertThatThrownBy(() -> execution.acceptCredits(foreign, quote.id())).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", owner.getId());
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
    }

    @Test void stoppedFarmCannotAcceptEvenAFullyCreditFundedQuote() {
        fund(10000); var quote = quote(targetPlan);
        jdbc.update("UPDATE farms SET status='SUSPENDED' WHERE id=?", farm);
        assertThatThrownBy(() -> execution.acceptCredits(farm, quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
    }

    @Test void rollbackRestoresCreditOriginalRightsAndQuoteReservationTogether() {
        fund(10000); var quote = quote(targetPlan);
        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
            execution.acceptCredits(farm, quote.id());
            throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture rollback");
        assertUnchanged();
        assertThat(balance()).isEqualTo(10000);
        assertThat(jdbc.queryForObject("SELECT reserved_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(5000);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_upgrade_quotes WHERE id=?", String.class, quote.id())).isEqualTo("PREPARED");
    }

    @Test void concurrentAcceptanceConvertsAndChargesOnce() throws Exception {
        fund(10000); var quote = quote(targetPlan);
        var ready = new CountDownLatch(2); var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> acceptTogether(quote.id(), ready, start));
            var second = executor.submit(() -> acceptTogether(quote.id(), ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue(); start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isEqualTo(second.get(30, TimeUnit.SECONDS));
        }
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(count("subscription_credit_journal")).isEqualTo(3);
        assertThat(balance()).isEqualTo(5000);
    }

    @Test void convertedTailDoesNotBecomeAnOverlapInRolloutDiagnostics() {
        fund(10000); execution.acceptCredits(farm,quote(targetPlan).id());
        assertThat(coverage.overlappingCoverage()).noneMatch(issue -> issue.farmId().equals(farm));
    }

    @Test void changedReservationCannotUnderpayAnAcceptedFrozenQuote() {
        fund(10000); var quote = quote(targetPlan);
        jdbc.update("UPDATE subscription_credit_reservations SET amount_vnd=4000 WHERE id=?",quote.id());
        jdbc.update("UPDATE subscription_credit_accounts SET reserved_vnd=4000 WHERE farm_id=?",farm);
        assertThatThrownBy(() -> execution.acceptCredits(farm,quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
    }

    @Test void upgradeDoesNotResetMonthlyAiUsageOrOutstandingAiReservations() {
        fund(10000);
        Instant month = now.atZone(ZoneOffset.UTC).withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();
        Instant end = month.atZone(ZoneOffset.UTC).plusMonths(1).toInstant();
        for (String meter : List.of("AGENT","VISION")) jdbc.update("INSERT INTO farm_ai_usage_buckets(farm_id,meter,period_start,period_end,used,reserved) VALUES (?,?,?,?,7,2)",
                farm,meter,Timestamp.from(month),Timestamp.from(end));
        execution.acceptCredits(farm,quote(targetPlan).id());
        assertThat(jdbc.queryForList("SELECT used FROM farm_ai_usage_buckets WHERE farm_id=?",Long.class,farm)).containsExactly(7L,7L);
        assertThat(jdbc.queryForList("SELECT reserved FROM farm_ai_usage_buckets WHERE farm_id=?",Long.class,farm)).containsExactly(2L,2L);
    }

    @Test void plainOrderCreationCannotBypassQuoteAcceptance() {
        assertThatThrownBy(() -> orders.prepare(farm,"bypass",new PrepareSubscriptionOrderRequest(targetPlan,0L,Operation.UPGRADE)))
                .isInstanceOf(AppException.class);
        assertUnchanged();
    }

    @Test void httpAcceptanceIsAuthenticatedScopedAndIdempotentWithoutClientMoney() throws Exception {
        fund(10000); var quote = quote(targetPlan);
        String token = tokens.generateToken(owner);
        for (int attempt=0;attempt<2;attempt++) {
            mvc.perform(post("/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/accept")
                            .header("Authorization","Bearer "+token).header("X-Farm-Id",farm)
                            .contentType("application/json").content("{}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                    .andExpect(jsonPath("$.data.quoteId").value(quote.id().toString()))
                    .andExpect(jsonPath("$.data.state").value("APPLIED"))
                    .andExpect(jsonPath("$.data.cashPaidVnd").value(0));
        }
        assertThat(count("subscription_upgrade_applications")).isEqualTo(1);
        assertThat(count("subscription_payment_events")).isEqualTo(1);
    }

    @Test void unauthenticatedHttpCannotAcceptAnOwnersQuote() throws Exception {
        fund(10000); var quote = quote(targetPlan);
        SecurityContextHolder.clearContext();
        mvc.perform(post("/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/accept")
                        .contentType("application/json").content("{}"))
                .andExpect(status().isUnauthorized());
        assertUnchanged();
    }

    @Test void httpFarmSelectorMismatchDoesNotConsumeCredit() throws Exception {
        fund(10000); var quote = quote(targetPlan);
        mvc.perform(post("/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/accept")
                        .header("Authorization","Bearer "+tokens.generateToken(owner)).header("X-Farm-Id",UUID.randomUUID())
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        assertUnchanged();
    }

    @Test void boughtFutureChangeIsConvertedOnceAndCannotActivateLater() {
        UUID future = UUID.randomUUID(); plan(future,15000,70);
        pay(future,15000,Operation.CHANGE);
        var quote = quote(targetPlan);
        assertThat(quote.generatedCreditVnd()).isEqualTo(20000);
        assertThat(quote.cashDueVnd()).isZero();
        execution.acceptCredits(farm,quote.id());
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_changes WHERE farm_id=?",String.class,farm)).isEqualTo("CONVERTED");
        assertThat(balance()).isZero();
        assertThat(coverage.overlappingCoverage()).noneMatch(issue -> issue.farmId().equals(farm));
        assertThat(count("subscription_payment_events")).isEqualTo(2);
    }

    @Test void explicitNewUpgradeSupersedesAnEarlierEndOfTermCancellation() {
        fund(10000);
        UUID subscription = jdbc.queryForObject("SELECT id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'",UUID.class,farm);
        var cancellation = cancellations.schedule(farm,"fixture-cancel",new SubscriptionCancellationRequest(subscription,originalEnd));
        execution.acceptCredits(farm,quote(targetPlan).id());
        assertThat(jdbc.queryForObject("SELECT status FROM farm_subscription_cancellations WHERE id=?",String.class,cancellation.id())).isEqualTo("SUPERSEDED");
        assertThat(policies.resolve(farm,now).planId()).isEqualTo(targetPlan);
    }

    @Test void delayedCreditCannotPushPublicReceiptBeyondExactIntegerBound() {
        fund(9007199254745991L);
        var quote = quote(targetPlan);
        assertThat(quote.creditBalanceAfterVnd()).isEqualTo(9007199254740991L);
        when(clock.instant()).thenReturn(now.plusSeconds(600));
        assertThatThrownBy(() -> execution.acceptCredits(farm,quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(balance()).isEqualTo(9007199254745991L);
    }

    @Test void prepaidSurplusAloneFundsTheNextUpgradeWithoutAnOperatorCreditGrant() {
        pay(Operation.RENEW); pay(Operation.RENEW); pay(Operation.RENEW);
        execution.acceptCredits(farm,quote(targetPlan).id());
        assertThat(balance()).isEqualTo(15000);
        UUID next = UUID.randomUUID(); plan(next,30000,200);
        var nextQuote = quote(next);
        assertThat(nextQuote.generatedCreditVnd()).isEqualTo(20000);
        assertThat(nextQuote.targetCostVnd()).isEqualTo(30000);
        assertThat(nextQuote.existingCreditReservedVnd()).isEqualTo(10000);
        assertThat(nextQuote.cashDueVnd()).isZero();
        execution.acceptCredits(farm,nextQuote.id());
        assertThat(balance()).isEqualTo(5000);
        assertThat(count("subscription_payment_events")).isEqualTo(4);
        assertThat(count("subscription_upgrade_applications")).isEqualTo(2);
        assertThat(policies.resolve(farm,now).planId()).isEqualTo(next);
        assertThat(coverage.overlappingCoverage()).noneMatch(issue -> issue.farmId().equals(farm));
    }

    @Test void cashCheckoutChargesTheFrozenDifferenceNotTheFullOfferAndDoesNotGrantRights() {
        var quote = quote(targetPlan);
        assertThat(quote.cashDueVnd()).isEqualTo(5000);
        var order = upgradeCheckout.prepare(farm,quote.id());
        assertThat(order.payableVnd()).isEqualTo(5000);
        assertThat(order.offer().price().longValueExact()).isEqualTo(20000);
        assertThat(order.upgradeQuoteId()).isEqualTo(quote.id());
        assertThat(order.expiresAt()).isEqualTo(quote.paymentDeadline());
        var ticket = dispatch.begin(farm,order.id(),"credit-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return"));
        assertThat(ticket.request().amount()).isEqualTo(5000);
        assertThat(ticket.request().expiresAt()).isEqualTo(quote.paymentDeadline());
        assertThat(quotes.get(farm,quote.id()).status()).isEqualTo("CHECKOUT");
        assertUnchanged();
        assertThat(balance()).isZero();
        assertThat(count("subscription_payment_events")).isEqualTo(1);
    }

    @Test void cashCheckoutReplayRetainsOneBoundOrderWithoutMintingConvertedCredit() {
        var quote = quote(targetPlan);
        var first = upgradeCheckout.prepare(farm,quote.id());
        assertThat(upgradeCheckout.prepare(farm,quote.id()).id()).isEqualTo(first.id());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=? AND operation='UPGRADE'",Integer.class,farm)).isEqualTo(1);
        assertThat(count("subscription_credit_journal")).isZero();
        assertUnchanged();
    }

    @Test void zeroCashCannotBeTurnedIntoAProviderCheckout() {
        fund(10000);
        var quote = quote(targetPlan);
        assertThatThrownBy(() -> upgradeCheckout.prepare(farm,quote.id())).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(count("subscription_orders")).isEqualTo(1);
    }

    @Test void expiredQuoteCannotCreateACashOrder() {
        var quote = quote(targetPlan);
        when(clock.instant()).thenReturn(quote.paymentDeadline());
        assertThatThrownBy(() -> upgradeCheckout.prepare(farm,quote.id())).isInstanceOf(AppException.class);
        assertThat(count("subscription_orders")).isEqualTo(1);
    }

    @Test void cashCheckoutRechecksPrepaidSourcesBeforeCreatingAnOrder() {
        var quote = quote(targetPlan);
        pay(Operation.RENEW);
        assertThatThrownBy(() -> upgradeCheckout.prepare(farm,quote.id())).isInstanceOf(AppException.class);
        assertThat(count("subscription_orders")).isEqualTo(2);
        assertUnchanged();
    }

    @Test void aCashOrderWithADifferentPayableAmountCannotDispatch() {
        var quote = quote(targetPlan);
        var order = upgradeCheckout.prepare(farm,quote.id());
        jdbc.update("UPDATE subscription_orders SET payable_vnd=4999 WHERE id=?",order.id());
        assertThatThrownBy(() -> dispatch.begin(farm,order.id(),"credit-upgrade-test",URI.create("https://app.example.test/cancel"),URI.create("https://app.example.test/return")))
                .isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?",Long.class,order.id())).isNull();
        assertUnchanged();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false,true})
    void revocationWhileTheOrderWriterWaitsRollsBackTheWholeCommand(boolean cash) throws Exception {
        if (!cash) fund(10000);
        var quote = quote(targetPlan);
        Object result = commandAfterUserForeignKeyWait(cash,quote.id(),connection -> {
            try (var statement = connection.prepareStatement("UPDATE users SET token_version=token_version+1 WHERE id=?")) {
                statement.setObject(1,owner.getId()); assertThat(statement.executeUpdate()).isEqualTo(1);
            }
        });
        assertThat(result).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(count("subscription_orders")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_upgrade_quotes WHERE id=?",String.class,quote.id())).isEqualTo("PREPARED");
        assertThat(balance()).isEqualTo(cash?0:10000);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false,true})
    void deadlineReachedWhileTheOrderWriterWaitsCannotCommitTheCommand(boolean cash) throws Exception {
        if (!cash) fund(10000);
        var quote = quote(targetPlan);
        Object result = commandAfterUserForeignKeyWait(cash,quote.id(),connection -> when(clock.instant()).thenReturn(quote.paymentDeadline()));
        assertThat(result).isInstanceOf(AppException.class);
        assertUnchanged();
        assertThat(count("subscription_orders")).isEqualTo(1);
        assertThat(balance()).isEqualTo(cash?0:10000);
    }

    @FunctionalInterface
    private interface DuringLock { void run(Connection connection) throws Exception; }

    private Object commandAfterUserForeignKeyWait(boolean cash,UUID quote,DuringLock during) throws Exception {
        try (var blocker = jdbc.getDataSource().getConnection(); var executor = Executors.newSingleThreadExecutor()) {
            blocker.setAutoCommit(false);
            int pid;
            try (var statement = blocker.createStatement(); var rows = statement.executeQuery("SELECT pg_backend_pid()")) {
                assertThat(rows.next()).isTrue(); pid=rows.getInt(1);
            }
            try (var statement = blocker.prepareStatement("SELECT id FROM users WHERE id=? FOR UPDATE")) {
                statement.setObject(1,owner.getId()); try (var rows=statement.executeQuery()) { assertThat(rows.next()).isTrue(); }
            }
            var command = executor.submit(() -> {
                var context = authenticate();
                try { return cash?upgradeCheckout.prepare(farm,quote):execution.acceptCredits(farm,quote); }
                catch (AppException rejected) { return rejected; }
                finally { SecurityContextHolder.clearContext();RequestContextHolder.resetRequestAttributes();context.requestCompleted(); }
            });
            try {
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3); boolean blocked=false;
                while (System.nanoTime()<deadline && !command.isDone()) {
                    blocked=Boolean.TRUE.equals(FreshPgActivity.queryForObject(jdbc, """
                            SELECT EXISTS(SELECT 1 FROM pg_stat_activity WHERE datname=current_database()
                              AND wait_event_type='Lock' AND ?=ANY(pg_blocking_pids(pid))
                              AND query ILIKE '%INSERT INTO subscription_orders%')
                            """,Boolean.class,pid));
                    if (blocked) break;
                    Thread.sleep(10);
                }
                assertThat(blocked).as("Command reached its order INSERT, after initial authorization and source checks").isTrue();
                during.run(blocker);blocker.commit();
            } finally { blocker.rollback(); }
            return command.get(15,TimeUnit.SECONDS);
        }
    }

    private Object acceptTogether(UUID quote, CountDownLatch ready, CountDownLatch start) throws Exception {
        var context = authenticate();
        try {
            ready.countDown(); if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Fixture timeout");
            return execution.acceptCredits(farm, quote);
        } finally {
            SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); context.requestCompleted();
        }
    }

    private ServletRequestAttributes authenticate() {
        var context = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(context);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        return context;
    }

    private UpgradeQuoteDto quote(UUID target) { return quotes.prepare(farm, UUID.randomUUID().toString(), new UpgradeQuoteRequest(target, 0L)); }
    private long balance() { return jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm); }
    private int count(String table) {
        if (table.equals("subscription_payment_events")) return jdbc.queryForObject("SELECT count(*) FROM subscription_payment_events e JOIN subscription_orders o ON o.id=e.subscription_order_id WHERE o.farm_id=?", Integer.class, farm);
        return jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, farm);
    }
    private void assertUnchanged() {
        assertThat(count("subscription_upgrade_applications")).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM farm_entitlement_terms WHERE farm_id=? AND converted_at IS NOT NULL", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", UUID.class, farm)).isEqualTo(originalPlan);
    }

    private void fund(long amount) {
        UUID historical = UUID.randomUUID();
        jdbc.update("INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin) VALUES (?,?,?,CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '30 days','LEGACY_COMPAT')", historical, farm, originalPlan);
        new TransactionTemplate(transactions).execute(status -> credits.credit(farm, "fixture-fund", "a".repeat(64), historical, amount));
    }

    private void plan(UUID id, int amount, int cattle) {
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Execution fixture',?,'VND',1,'ACTIVE')", id, "CREDIT_" + id, amount);
        EntitlementTestFixtures.configure(jdbc, id);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,activeCattle}',to_jsonb(?::integer)) WHERE id=?", cattle, id);
    }

    private void pay(Operation operation) {
        pay(originalPlan,10000,operation);
    }

    private void pay(UUID plan, int amount, Operation operation) {
        UUID order = orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(plan, 0L, operation)).id();
        var ticket = dispatch.begin(farm, order, "credit-upgrade-test", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        String reference = "credit-" + UUID.randomUUID();
        dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), amount, reference, URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr"));
        var accepted = settlements.accept("credit-upgrade-test", new VerifiedPaymentEvent(ticket.request().orderCode(), amount, "VND", reference, reference, "00", true, "2026-11-10 00:00:00", "fixture-hash-" + reference));
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
    }
}
