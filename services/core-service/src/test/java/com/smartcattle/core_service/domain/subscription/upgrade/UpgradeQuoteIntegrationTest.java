package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.auth.entity.User;
import com.smartcattle.core_service.domain.auth.repository.UserRepository;
import com.smartcattle.core_service.domain.auth.service.JwtService;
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
import org.springframework.dao.DataAccessException;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

@SpringBootTest(properties = {"app.subscription.upgrades.enabled=true", "app.subscription.renewal.window-days=-1"})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UpgradeQuoteIntegrationTest {
    private static final AgentQuotaTestSchema SCHEMA = new AgentQuotaTestSchema();
    @DynamicPropertySource static void properties(DynamicPropertyRegistry registry) { SCHEMA.bind(registry); }
    @AfterAll static void cleanup(@Autowired JdbcTemplate jdbc) { SCHEMA.drop(jdbc); }
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired SubscriptionOrderService orders;
    @Autowired PaymentDispatchService dispatch;
    @Autowired PaymentSettlementService settlements;
    @Autowired UpgradeQuoteService quotes;
    @Autowired UpgradeCheckoutService checkouts;
    @Autowired SubscriptionCreditLedgerRepository credits;
    @Autowired JwtService tokens;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoBean(name="subscriptionUpgradeClock") Clock clock;
    private UUID farm;
    private UUID currentPlan;
    private UUID targetPlan;
    private User owner;
    private Instant quoteAt;
    private Instant currentEnd;
    private ServletRequestAttributes request;

    @BeforeEach void fixture() {
        String name = "upgrade_quote_" + UUID.randomUUID();
        owner = users.saveAndFlush(User.builder().username(name).email(name + "@example.test").password("fixture-only").build());
        farm = UUID.randomUUID(); currentPlan = UUID.randomUUID(); targetPlan = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Upgrade quote fixture')", farm);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",
                UUID.randomUUID(), farm, owner.getId());
        plan(currentPlan, 10000, 1, 50);
        plan(targetPlan, 20000, 1, 100);
        request = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(request);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        pay(Operation.PURCHASE);
        Instant start = jdbc.queryForObject("SELECT effective_at FROM farm_entitlement_terms WHERE farm_id=?", Timestamp.class, farm).toInstant();
        currentEnd = jdbc.queryForObject("SELECT expires_at FROM farm_entitlement_terms WHERE farm_id=?", Timestamp.class, farm).toInstant();
        quoteAt = start.plus(Duration.between(start, currentEnd).dividedBy(2)).truncatedTo(ChronoUnit.MICROS);
        when(clock.instant()).thenReturn(quoteAt);
    }

    @AfterEach void clear() {
        SecurityContextHolder.clearContext(); RequestContextHolder.resetRequestAttributes(); request.requestCompleted();
    }

    @Test void simpleUpgradeKeepsExpiryAndQuotesOnlyRemainingPriceDifference() {
        var quote = prepare("same-period");
        assertThat(quote.mode()).isEqualTo(UpgradeQuoteDto.Mode.KEEP_EXPIRY);
        assertThat(quote.targetCostVnd()).isEqualTo(10000);
        assertThat(quote.generatedCreditVnd()).isEqualTo(5000);
        assertThat(quote.cashDueVnd()).isEqualTo(5000);
        assertThat(quote.fixedTermEnd()).isEqualTo(currentEnd);
        assertThat(quote.paymentDeadline()).isEqualTo(quoteAt.plusSeconds(900));
        assertThat(quote.sources()).hasSize(1);
        assertNoGrantOrNewCheckout();
    }

    @Test void prepaidRenewalIsConvertedToCreditInsteadOfDiscardedOrProratedAcrossCombinedExpiry() {
        pay(Operation.RENEW);
        var quote = prepare("prepaid");
        assertThat(quote.mode()).isEqualTo(UpgradeQuoteDto.Mode.NEW_TERM);
        assertThat(quote.targetCostVnd()).isEqualTo(20000);
        assertThat(quote.generatedCreditVnd()).isEqualTo(15000);
        assertThat(quote.cashDueVnd()).isEqualTo(5000);
        assertThat(quote.fixedTermEnd()).isNull();
        assertThat(quote.termMonths()).isEqualTo(1);
        assertThat(quote.sources()).hasSize(2);
        assertNoGrantOrNewCheckout();
    }

    @Test void aDifferentBillingIntervalStartsANewFullTermAndCreditsOldUnusedValue() {
        jdbc.update("UPDATE service_plans SET price=200000,billing_period_months=12 WHERE id=?", targetPlan);
        var quote = prepare("cross-interval");
        assertThat(quote.mode()).isEqualTo(UpgradeQuoteDto.Mode.NEW_TERM);
        assertThat(quote.termMonths()).isEqualTo(12);
        assertThat(quote.targetCostVnd()).isEqualTo(200000);
        assertThat(quote.cashDueVnd()).isEqualTo(195000);
    }

    @Test void surplusIsQuotedAsCreditNotNegativeCashOrAnAutomaticRefund() {
        pay(Operation.RENEW); pay(Operation.RENEW); pay(Operation.RENEW);
        var quote = prepare("surplus");
        assertThat(quote.generatedCreditVnd()).isEqualTo(35000);
        assertThat(quote.cashDueVnd()).isZero();
        assertThat(quote.creditBalanceAfterVnd()).isEqualTo(15000);
        assertNoGrantOrNewCheckout();
    }

    @Test void replayReturnsTheFrozenQuoteEvenAfterCatalogAndClockChanges() {
        var quote = prepare("replay");
        when(clock.instant()).thenReturn(quoteAt.plusSeconds(10));
        jdbc.update("UPDATE service_plans SET price=90000,version=version+1 WHERE id=?", targetPlan);
        assertThat(prepare("replay")).isEqualTo(quote);
        assertThat(quotes.get(farm, quote.id())).isEqualTo(quote);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm))
                .isEqualTo(1);
    }

    @Test void sameKeyCannotBecomeADifferentRequestAndAnotherOpenQuoteCannotDoubleReserve() {
        prepare("one");
        assertThatThrownBy(() -> quotes.prepare(farm, "one", new UpgradeQuoteRequest(currentPlan, 0L)))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> prepare("two")).isInstanceOf(AppException.class);
    }

    @Test void expiredNeverDispatchedQuoteReleasesItsReservationAndCanBeReplaced() {
        var previous = prepare("old");
        when(clock.instant()).thenReturn(previous.paymentDeadline());
        assertThat(quotes.get(farm, previous.id()).status()).isEqualTo("EXPIRED");
        var next = prepare("new");
        assertThat(next.id()).isNotEqualTo(previous.id());
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, previous.id()))
                .isEqualTo("RELEASED");
    }

    @Test void expiredNeverDispatchedCheckoutReleasesItsHoldAndCanBeReplaced() {
        fundExistingCredit(1000);
        var previous = prepare("local-checkout");
        var order = checkouts.prepare(farm, previous.id());
        when(clock.instant()).thenReturn(previous.paymentDeadline());

        var next = prepare("replacement-checkout");

        assertThat(next.id()).isNotEqualTo(previous.id());
        assertThat(quotes.get(farm, previous.id()).status()).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order.id()))
                .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, previous.id()))
                .isEqualTo("RELEASED");
        assertThat(next.existingCreditReservedVnd()).isEqualTo(1000);
        assertThat(new TransactionTemplate(transactionManager).execute(status -> credits.balance(farm)).reservedVnd()).isEqualTo(1000);
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", UUID.class, farm))
                .isEqualTo(currentPlan);
    }

    @Test void previouslyExpiredLocalOrderDoesNotStrandItsQuoteReservation() {
        var previous = prepare("already-expired-order");
        var order = checkouts.prepare(farm, previous.id());
        when(clock.instant()).thenReturn(previous.paymentDeadline());
        jdbc.update("UPDATE subscription_orders SET status='EXPIRED' WHERE id=?", order.id());

        assertThat(prepare("after-local-order-expiry").id()).isNotEqualTo(previous.id());
        assertThat(quotes.get(farm, previous.id()).status()).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, previous.id()))
                .isEqualTo("RELEASED");
    }

    @Test void checkoutExpiryAndReservationReleaseRollBackWithReplacement() {
        fundExistingCredit(1000);
        var previous = prepare("rollback-expiry");
        var order = checkouts.prepare(farm, previous.id());
        when(clock.instant()).thenReturn(previous.paymentDeadline());

        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> {
            prepare("rolled-back-replacement");
            throw new IllegalStateException("fixture expiry rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture expiry rollback");

        assertThat(quotes.get(farm, previous.id()).status()).isEqualTo("CHECKOUT");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_orders WHERE id=?", String.class, order.id()))
                .isEqualTo("PREPARED");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, previous.id()))
                .isEqualTo("HELD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void checkoutBeforeDeadlineCannotReleaseItsReservation() {
        var previous = prepare("still-open-checkout");
        checkouts.prepare(farm, previous.id());
        when(clock.instant()).thenReturn(previous.paymentDeadline().minusNanos(1000));
        assertCheckoutRetained(previous, "before-deadline");
    }

    @Test void creatingCheckoutCannotBeReleasedByLocalExpiry() {
        var previous = prepare("creating-checkout");
        var order = checkouts.prepare(farm, previous.id());
        dispatch.begin(farm, order.id(), "upgrade-quote-test", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        when(clock.instant()).thenReturn(previous.paymentDeadline());
        assertCheckoutRetained(previous, "after-creating");
    }

    @Test void uncertainProviderCheckoutCannotBeReleasedByLocalExpiry() {
        var previous = prepare("uncertain-checkout");
        var order = checkouts.prepare(farm, previous.id());
        var ticket = dispatch.begin(farm, order.id(), "upgrade-quote-test", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        dispatch.uncertain(ticket);
        when(clock.instant()).thenReturn(previous.paymentDeadline());
        assertCheckoutRetained(previous, "after-uncertain");
    }

    @Test void paidCheckoutCannotBeReleasedByLocalExpiryEvenBeforeApplication() {
        var previous = prepare("paid-checkout");
        var order = checkouts.prepare(farm, previous.id());
        var ticket = dispatch.begin(farm, order.id(), "upgrade-quote-test", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        String reference = "paid-" + UUID.randomUUID();
        dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), ticket.request().amount(), reference,
                URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr"));
        var accepted = settlements.accept("upgrade-quote-test", new VerifiedPaymentEvent(ticket.request().orderCode(),
                ticket.request().amount(), "VND", reference, reference, "00", true, previous.quotedAt().toString(), "fixture-" + reference));
        assertThat(accepted.state()).isEqualTo("VERIFIED");
        when(clock.instant()).thenReturn(previous.paymentDeadline());
        assertCheckoutRetained(previous, "after-paid");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_payment_settlements WHERE id=?", String.class, accepted.settlementId()))
                .isEqualTo("VERIFIED_PENDING_APPLY");
    }

    private void assertCheckoutRetained(UpgradeQuoteDto previous, String key) {
        assertThatThrownBy(() -> prepare(key)).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(quotes.get(farm, previous.id()).status()).isEqualTo("CHECKOUT");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, previous.id()))
                .isEqualTo("HELD");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void workerRevocationAndStaleGlobalTokenCannotPrepareOrReadAnOwnersQuote() {
        var quote = prepare("owner");
        jdbc.update("UPDATE farm_memberships SET status='DISABLED' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        assertThatThrownBy(() -> quotes.get(farm, quote.id())).isInstanceOfSatisfying(AppException.class,
                failure -> assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        jdbc.update("UPDATE farm_memberships SET status='ACTIVE',farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        assertThatThrownBy(() -> quotes.get(farm, quote.id())).isInstanceOf(AppException.class);
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE farm_id=? AND user_id=?", farm, owner.getId());
        jdbc.update("UPDATE users SET token_version=token_version+1 WHERE id=?", owner.getId());
        assertThatThrownBy(() -> quotes.prepare(farm, "stale", new UpgradeQuoteRequest(targetPlan, 0L)))
                .isInstanceOf(AppException.class);
    }

    @Test void aForeignFarmCannotReadAQuoteByKnowingItsId() {
        var quote = prepare("owner");
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign quote farm')", foreign);
        assertThatThrownBy(() -> quotes.get(foreign, quote.id())).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> quotes.prepare(foreign, "foreign", new UpgradeQuoteRequest(targetPlan, 0L)))
                .isInstanceOf(AppException.class);
    }

    @Test void catalogVersionOrActualRightsCannotBeBypassedByPremiumNameOrPrice() {
        assertThatThrownBy(() -> quotes.prepare(farm, "stale-version", new UpgradeQuoteRequest(targetPlan, 1L)))
                .isInstanceOf(AppException.class);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,workerSeats}','1'::jsonb) WHERE id=?", targetPlan);
        assertThatThrownBy(() -> prepare("not-an-upgrade")).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm))
                .isZero();
    }

    @Test void authenticatedHttpQuoteUsesServerAmountsAndApiEnvelope() throws Exception {
        String body = "{\"targetPlanId\":\"" + targetPlan + "\",\"expectedPlanVersion\":0}";
        String result = mvc.perform(post("/farms/" + farm + "/subscription/upgrade-quotes")
                        .header("Authorization", "Bearer " + tokens.generateToken(owner))
                        .header("X-Farm-Id", farm).header("Idempotency-Key", "http")
                        .contentType("application/json").content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.cashDueVnd").value(5000))
                .andExpect(jsonPath("$.data.mode").value("KEEP_EXPIRY"))
                .andReturn().getResponse().getContentAsString();
        assertThat(result).doesNotContain("settlementId", "requestFingerprint", "sourceFingerprint");
        UUID quoteId = jdbc.queryForObject("SELECT id FROM subscription_upgrade_quotes WHERE farm_id=?", UUID.class, farm);
        mvc.perform(get("/farms/" + farm + "/subscription/upgrade-quotes/" + quoteId)
                        .header("Authorization", "Bearer " + tokens.generateToken(owner)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(quoteId.toString()));
        assertNoGrantOrNewCheckout();
    }

    @Test void concurrentReplayCreatesOnlyOneQuoteAndReservation() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> concurrentQuote("same", ready, start));
            var second = pool.submit(() -> concurrentQuote("same", ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(30, TimeUnit.SECONDS)).isNotEqualTo("CONFLICT").isEqualTo(second.get(30, TimeUnit.SECONDS));
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_reservations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        assertNoGrantOrNewCheckout();
    }

    @Test void httpCashCheckoutUsesOnlyTheFrozenQuoteAndReplaysOneOrder() throws Exception {
        var quote=prepare("http-cash-checkout");
        String path="/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/checkout";
        String token=tokens.generateToken(owner);
        mvc.perform(post(path).header("Authorization","Bearer "+token).header("X-Farm-Id",farm)
                        .contentType("application/json").content("{\"payableVnd\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.code").value("SUCCESS"))
                .andExpect(jsonPath("$.data.operation").value("UPGRADE"))
                .andExpect(jsonPath("$.data.upgradeQuoteId").value(quote.id().toString()))
                .andExpect(jsonPath("$.data.payableVnd").value(5000))
                .andExpect(jsonPath("$.data.offer.price").value(20000))
                .andExpect(jsonPath("$.data.status").value("PREPARED"));
        UUID id=jdbc.queryForObject("SELECT id FROM subscription_orders WHERE upgrade_quote_id=?",UUID.class,quote.id());
        mvc.perform(post(path).header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.id").value(id.toString()));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE upgrade_quote_id=?",Integer.class,quote.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT provider_order_code FROM subscription_orders WHERE id=?",Long.class,id)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_applications WHERE farm_id=?",Integer.class,farm)).isZero();
    }

    @Test void httpCheckoutCannotUseForeignQuoteOrMismatchedSelector() throws Exception {
        var quote=prepare("http-checkout-scope");String token=tokens.generateToken(owner);
        String path="/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/checkout";
        mvc.perform(post(path).header("Authorization","Bearer "+token).header("X-Farm-Id",UUID.randomUUID()))
                .andExpect(status().isBadRequest());
        UUID foreign=UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign checkout fixture')",foreign);
        jdbc.update("INSERT INTO farm_memberships(id,farm_id,user_id,farm_role) VALUES (?,?,?,'FARM_OWNER')",UUID.randomUUID(),foreign,owner.getId());
        mvc.perform(post("/farms/"+foreign+"/subscription/upgrade-quotes/"+quote.id()+"/checkout")
                        .header("Authorization","Bearer "+token))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE upgrade_quote_id=?",Integer.class,quote.id())).isZero();
    }

    @Test void httpCheckoutRequiresTheCurrentOwnerAndUnexpiredQuote() throws Exception {
        var quote=prepare("http-checkout-access");String token=tokens.generateToken(owner);
        String path="/farms/"+farm+"/subscription/upgrade-quotes/"+quote.id()+"/checkout";
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        jdbc.update("UPDATE farm_memberships SET farm_role='FIELD_WORKER' WHERE farm_id=? AND user_id=?",farm,owner.getId());
        mvc.perform(post(path).header("Authorization","Bearer "+token)).andExpect(status().isForbidden());
        jdbc.update("UPDATE farm_memberships SET farm_role='FARM_OWNER' WHERE farm_id=? AND user_id=?",farm,owner.getId());
        when(clock.instant()).thenReturn(quote.paymentDeadline());
        mvc.perform(post(path).header("Authorization","Bearer "+token)).andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE upgrade_quote_id=?",Integer.class,quote.id())).isZero();
    }

    @Test void competingKeysCannotReserveForTwoOpenQuotes() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> concurrentQuote("first", ready, start));
            var second = pool.submit(() -> concurrentQuote("second", ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
                    .filteredOn(value -> !value.equals("CONFLICT")).hasSize(1);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_reservations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void rollbackLeavesNoQuoteReservationOrCapturedMoney() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).execute(status -> {
            prepare("rollback");
            throw new IllegalStateException("fixture rollback");
        })).isInstanceOf(IllegalStateException.class).hasMessage("fixture rollback");
        for (String table : List.of("subscription_upgrade_quotes", "subscription_credit_reservations", "subscription_monetary_segments", "subscription_credit_accounts")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE farm_id=?", Integer.class, farm)).isZero();
        }
        assertNoGrantOrNewCheckout();
    }

    @Test void anExpiredReplayDoesNotCreateANewFinancialCommitment() {
        var quote = prepare("expire-replay");
        when(clock.instant()).thenReturn(quote.paymentDeadline());
        assertThat(prepare("expire-replay").id()).isEqualTo(quote.id());
        assertThat(prepare("expire-replay").status()).isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_reservations WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
        assertNoGrantOrNewCheckout();
    }

    @Test void displayedSnapshotCannotBeChangedAfterItHasBeenQuoted() {
        var quote = prepare("immutable");
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_upgrade_quotes SET target_offer=jsonb_set(target_offer,'{price}','1'::jsonb) WHERE id=?", quote.id()))
                .isInstanceOf(DataAccessException.class);
        assertThat(quotes.get(farm, quote.id())).isEqualTo(quote);
    }

    @Test void quoteReservesExistingCreditButDoesNotSpendItOrMintUnusedSourceValue() {
        fundExistingCredit(3000);
        var quote = prepare("existing-credit");
        assertThat(quote.generatedCreditVnd()).isEqualTo(5000);
        assertThat(quote.existingCreditReservedVnd()).isEqualTo(3000);
        assertThat(quote.cashDueVnd()).isEqualTo(2000);
        assertThat(quote.creditBalanceAfterVnd()).isZero();
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(3000);
        assertThat(jdbc.queryForObject("SELECT reserved_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(3000);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void expiredLocalQuoteReleasesRealCreditBeforeAnotherQuoteCanReserveIt() {
        fundExistingCredit(10000);
        var quote = prepare("funded-old");
        assertThat(quote.existingCreditReservedVnd()).isEqualTo(5000);
        assertThat(quote.cashDueVnd()).isZero();
        assertThat(quote.creditBalanceAfterVnd()).isEqualTo(5000);
        when(clock.instant()).thenReturn(quote.paymentDeadline());
        var replacement = prepare("funded-new");
        assertThat(jdbc.queryForObject("SELECT status FROM subscription_credit_reservations WHERE id=?", String.class, quote.id())).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("SELECT balance_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm)).isEqualTo(10000);
        assertThat(jdbc.queryForObject("SELECT reserved_vnd FROM subscription_credit_accounts WHERE farm_id=?", Long.class, farm))
                .isEqualTo(replacement.existingCreditReservedVnd());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isEqualTo(1);
    }

    @Test void incompleteFuturePaidEvidenceCannotDisappearFromThePublicQuote() {
        pay(Operation.RENEW);
        jdbc.update("UPDATE subscription_payment_settlements SET status='RETRYABLE' WHERE subscription_order_id IN (SELECT source_order_id FROM farm_entitlement_terms WHERE farm_id=? AND effective_at>?)",
                farm, Timestamp.from(quoteAt));
        assertThatThrownBy(() -> prepare("missing-future-proof")).isInstanceOf(AppException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_reservations WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    @Test void sameEndQuoteCannotOfferPaymentPastTheServiceExpiry() {
        when(clock.instant()).thenReturn(currentEnd.minusSeconds(30));
        var quote = prepare("nearly-expired");
        assertThat(quote.paymentDeadline()).isEqualTo(currentEnd);
        assertThat(quote.fixedTermEnd()).isEqualTo(currentEnd);
    }

    private void fundExistingCredit(long amount) {
        UUID historical = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                VALUES (?,?,?,CURRENT_TIMESTAMP-INTERVAL '60 days',CURRENT_TIMESTAMP-INTERVAL '30 days','LEGACY_COMPAT')
                """, historical, farm, currentPlan);
        new TransactionTemplate(transactionManager).execute(status -> credits.credit(farm, "fixture-existing-credit", "c".repeat(64), historical, amount));
    }

    private String concurrentQuote(String key, CountDownLatch ready, CountDownLatch start) throws Exception {
        var threadRequest = new ServletRequestAttributes(new MockHttpServletRequest());
        RequestContextHolder.setRequestAttributes(threadRequest);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(owner, null, List.of()));
        try {
            ready.countDown();
            if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Concurrent fixture did not start");
            return prepare(key).id().toString();
        } catch (AppException conflict) {
            assertThat(conflict.getErrorCode()).isEqualTo(ErrorCode.CONFLICT);
            return "CONFLICT";
        } finally {
            SecurityContextHolder.clearContext();
            RequestContextHolder.resetRequestAttributes();
            threadRequest.requestCompleted();
        }
    }

    @Test void mismatchedFarmSelectorCannotCreateQuote() throws Exception {
        mvc.perform(post("/farms/" + farm + "/subscription/upgrade-quotes")
                        .header("Authorization", "Bearer " + tokens.generateToken(owner))
                        .header("X-Farm-Id", UUID.randomUUID()).header("Idempotency-Key", "selector")
                        .contentType("application/json").content("{\"targetPlanId\":\"" + targetPlan + "\",\"expectedPlanVersion\":0}"))
                .andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_upgrade_quotes WHERE farm_id=?", Integer.class, farm)).isZero();
    }

    private UpgradeQuoteDto prepare(String key) {
        return quotes.prepare(farm, key, new UpgradeQuoteRequest(targetPlan, 0L));
    }

    private void assertNoGrantOrNewCheckout() {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM subscription_orders WHERE farm_id=? AND settlement_applied_at IS NULL", Integer.class, farm)).isZero();
        assertThat(jdbc.queryForObject("SELECT service_plan_id FROM farm_subscriptions WHERE farm_id=? AND status='ACTIVE'", UUID.class, farm))
                .isEqualTo(currentPlan);
    }

    private void plan(UUID id, int amount, int months, int cattle) {
        jdbc.update("INSERT INTO service_plans(id,code,name,price,currency,billing_period_months,status) VALUES (?,?,'Quote offer',?,'VND',?,'ACTIVE')",
                id, "QUOTE_" + id, amount, months);
        EntitlementTestFixtures.configure(jdbc, id);
        jdbc.update("UPDATE service_plans SET entitlement_policy=jsonb_set(entitlement_policy,'{limits,activeCattle}',to_jsonb(?::integer)) WHERE id=?", cattle, id);
    }

    private void pay(Operation operation) {
        UUID order = orders.prepare(farm, UUID.randomUUID().toString(), new PrepareSubscriptionOrderRequest(currentPlan, 0L, operation)).id();
        var ticket = dispatch.begin(farm, order, "upgrade-quote-test", URI.create("https://app.example.test/cancel"), URI.create("https://app.example.test/return"));
        String reference = "quote-" + UUID.randomUUID();
        dispatch.complete(ticket, new PaymentLink(ticket.request().orderCode(), 10000, reference, URI.create("https://pay.payos.vn/web/fixture"), "fixture-qr"));
        var accepted = settlements.accept("upgrade-quote-test", new VerifiedPaymentEvent(ticket.request().orderCode(), 10000,
                "VND", reference, reference, "00", true, "2026-11-09 00:00:00", "fixture-hash-" + reference));
        assertThat(settlements.apply(accepted.eventId()).state()).isEqualTo("APPLIED");
    }
}
