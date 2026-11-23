package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.testsupport.ai.AiUsageTestDatabase;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SubscriptionCreditLedgerIntegrationTest extends AiUsageTestDatabase {
    private SubscriptionCreditLedgerRepository ledger;
    private TransactionTemplate transactions;
    private static final String FINGERPRINT = "a".repeat(64);

    @BeforeEach void ledger() {
        ledger = new SubscriptionCreditLedgerRepository(jdbc);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
    }

    @Test void sourceConversionAndItsReplayCreditOnlyOnce() {
        UUID term = term(farm);
        UUID entry = tx(() -> ledger.credit(farm, "conversion", FINGERPRINT, term, 100));
        assertThat(tx(() -> ledger.credit(farm, "conversion", FINGERPRINT, term, 100))).isEqualTo(entry);
        assertBalance(100, 0);
        assertThat(journalCount()).isEqualTo(1);
    }

    @Test void differentKeyCannotConvertTheSameTermAgain() {
        UUID term = term(farm);
        tx(() -> ledger.credit(farm, "one", FINGERPRINT, term, 100));
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "two", FINGERPRINT, term, 100)))
                .isInstanceOf(AppException.class);
        assertBalance(100, 0);
    }

    @Test void aReusedKeyWithDifferentPayloadCannotReplayAnotherAmount() {
        UUID term = term(farm);
        tx(() -> ledger.credit(farm, "one", FINGERPRINT, term, 100));
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "one", FINGERPRINT, term, 101)))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "one", "b".repeat(64), term, 100)))
                .isInstanceOf(AppException.class);
        assertBalance(100, 0);
    }

    @Test void foreignTermCannotCreateCreditForThisFarm() {
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Foreign ledger farm')", foreign);
        UUID term = term(foreign);
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "foreign", FINGERPRINT, term, 100)))
                .isInstanceOf(AppException.class);
        assertBalance(0, 0);
        assertThat(journalCount()).isZero();
    }

    @Test void reservationPreventsSpendingTheSameCreditOnASecondQuote() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        assertBalance(100, 80);
        assertThatThrownBy(() -> tx(() -> ledger.reserve(farm, UUID.randomUUID(), FINGERPRINT, 21,
                Instant.now().plusSeconds(900)))).isInstanceOf(AppException.class);
        assertBalance(100, 80);
    }

    @Test void consumptionIsAtomicAndIdempotent() {
        fund(100);
        UUID quote = UUID.randomUUID();
        Instant expiry = Instant.now().plusSeconds(900);
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, expiry));
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, expiry));
        UUID entry = tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null));
        assertThat(tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null))).isEqualTo(entry);
        assertBalance(20, 0);
        assertThat(journalCount()).isEqualTo(2);
        assertThatThrownBy(() -> tx(() -> { ledger.release(farm, quote, FINGERPRINT); return null; }))
                .isInstanceOf(AppException.class);
    }

    @Test void releaseReturnsAvailabilityButDoesNotMintMoneyOrMakeTerminalQuoteSpendable() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        tx(() -> { ledger.release(farm, quote, FINGERPRINT); return null; });
        tx(() -> { ledger.release(farm, quote, FINGERPRINT); return null; });
        assertBalance(100, 0);
        assertThat(journalCount()).isEqualTo(1);
        assertThatThrownBy(() -> tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null)))
                .isInstanceOf(AppException.class);
    }

    @Test void reverseAddsACompensatingEntryRatherThanEditingTheJournal() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        UUID debit = tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null));
        UUID reversal = tx(() -> ledger.reverse(farm, "reverse", FINGERPRINT, debit));
        assertThat(tx(() -> ledger.reverse(farm, "reverse", FINGERPRINT, debit))).isEqualTo(reversal);
        assertBalance(100, 0);
        assertThat(journalCount()).isEqualTo(3);
        assertThatThrownBy(() -> tx(() -> ledger.reverse(farm, "other-reverse", FINGERPRINT, debit)))
                .isInstanceOf(AppException.class);
    }

    @Test void reversalCannotSpendReservedCreditOrCreateNegativeBalance() {
        UUID credit = fund(100);
        tx(() -> ledger.reserve(farm, UUID.randomUUID(), FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        assertThatThrownBy(() -> tx(() -> ledger.reverse(farm, "reverse", FINGERPRINT, credit)))
                .isInstanceOf(AppException.class);
        assertBalance(100, 80);
        assertThat(journalCount()).isEqualTo(1);
    }

    @Test void rollbackLeavesNeitherJournalNorBalanceMovement() {
        UUID term = term(farm);
        transactions.executeWithoutResult(status -> {
            ledger.credit(farm, "rolled-back", FINGERPRINT, term, 100);
            status.setRollbackOnly();
        });
        assertBalance(0, 0);
        assertThat(journalCount()).isZero();
    }

    @Test void journalRejectsUpdatesAndDeletesEvenThroughRawSql() {
        UUID credit = fund(100);
        assertThatThrownBy(() -> jdbc.update("UPDATE subscription_credit_journal SET delta_vnd=101 WHERE id=?", credit))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> jdbc.update("DELETE FROM subscription_credit_journal WHERE id=?", credit))
                .isInstanceOf(DataAccessException.class);
        assertBalance(100, 0);
        assertThat(journalCount()).isEqualTo(1);
    }

    @Test void zeroCreditConsumptionCreatesNoExternalPaymentAndReplaysExactly() {
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 0, Instant.now().plusSeconds(900)));
        UUID debit = tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null));
        assertThat(tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null))).isEqualTo(debit);
        assertBalance(0, 0);
        assertThat(journalCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM subscription_payment_events e
                JOIN subscription_orders o ON o.id=e.subscription_order_id WHERE o.farm_id=?
                """, Integer.class, farm))
                .isZero();
    }

    @Test void twoConcurrentQuotesCannotOverReserve() throws Exception {
        fund(100);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> reserveTogether(ready, start));
            var second = pool.submit(() -> reserveTogether(ready, start));
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            assertThat(first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS)).isEqualTo(1);
        } finally { start.countDown(); }
        assertBalance(100, 80);
    }

    @Test void invalidMoneyAndUnknownTransactionCannotWritePartialState() {
        assertThatThrownBy(() -> ledger.credit(farm, "no-tx", FINGERPRINT, term(farm), 100))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "negative", FINGERPRINT, term(farm), -1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tx(() -> ledger.reserve(farm, UUID.randomUUID(), FINGERPRINT, -1,
                Instant.now().plusSeconds(900)))).isInstanceOf(IllegalArgumentException.class);
        assertBalance(0, 0);
    }

    @Test void aReservationIdentityCannotBeRepurposedToAnotherChargeOrDeadline() {
        fund(100);
        UUID quote = UUID.randomUUID();
        Instant expiry = Instant.now().plusSeconds(900);
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, expiry));
        assertThatThrownBy(() -> tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 70, expiry)))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, expiry.plusSeconds(1))))
                .isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tx(() -> ledger.consumeConverted(farm, quote, "b".repeat(64), 0, null)))
                .isInstanceOf(AppException.class);
        assertBalance(100, 80);
    }

    @Test void foreignFarmCannotConsumeOrReleaseAnotherFarmsReservation() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        UUID foreign = UUID.randomUUID();
        jdbc.update("INSERT INTO farms(id,name) VALUES (?,'Other ledger farm')", foreign);
        assertThatThrownBy(() -> tx(() -> ledger.consumeConverted(foreign, quote, FINGERPRINT, 0, null))).isInstanceOf(AppException.class);
        assertThatThrownBy(() -> tx(() -> { ledger.release(foreign, quote, FINGERPRINT); return null; }))
                .isInstanceOf(AppException.class);
        assertBalance(100, 80);
    }

    @Test void conversionOverflowRollsBackWithoutASecondJournalEntry() {
        fund(Long.MAX_VALUE);
        UUID anotherTerm = term(farm);
        assertThatThrownBy(() -> tx(() -> ledger.credit(farm, "overflow", FINGERPRINT, anotherTerm, 1)))
                .isInstanceOf(ArithmeticException.class);
        assertBalance(Long.MAX_VALUE, 0);
        assertThat(journalCount()).isEqualTo(1);
    }

    @Test void rolledBackConsumptionRetainsTheOriginalReservationAndBalance() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        transactions.executeWithoutResult(status -> {
            ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null);
            status.setRollbackOnly();
        });
        assertBalance(100, 80);
        assertThat(journalCount()).isEqualTo(1);
        tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null));
        assertBalance(20, 0);
    }

    @Test void expiredLocalReservationDoesNotAutomaticallyReleasePotentiallyPaidCredit() {
        fund(100);
        UUID quote = UUID.randomUUID();
        tx(() -> ledger.reserve(farm, quote, FINGERPRINT, 80, Instant.now().plusSeconds(900)));
        // Simulates a late provider observation: expiry alone is not proof that checkout was unpaid.
        jdbc.update("""
                UPDATE subscription_credit_reservations SET created_at=CURRENT_TIMESTAMP-INTERVAL '2 days',
                    expires_at=CURRENT_TIMESTAMP-INTERVAL '1 day' WHERE id=? AND farm_id=?
                """, quote, farm);
        assertBalance(100, 80);
        tx(() -> ledger.consumeConverted(farm, quote, FINGERPRINT, 0, null));
        assertBalance(20, 0);
    }

    @Test void expiredNewReservationIsRejectedBeforeAnyMoneyIsReserved() {
        fund(100);
        assertThatThrownBy(() -> tx(() -> ledger.reserve(farm, UUID.randomUUID(), FINGERPRINT, 80,
                Instant.now().minusSeconds(1)))).isInstanceOf(AppException.class);
        assertBalance(100, 0);
    }

    private int reserveTogether(CountDownLatch ready, CountDownLatch start) throws Exception {
        ready.countDown(); start.await(10, TimeUnit.SECONDS);
        try {
            tx(() -> ledger.reserve(farm, UUID.randomUUID(), FINGERPRINT, 80, Instant.now().plusSeconds(900)));
            return 1;
        } catch (AppException conflict) { return 0; }
    }

    private UUID fund(long amount) {
        UUID term = term(farm);
        return tx(() -> ledger.credit(farm, "fund", FINGERPRINT, term, amount));
    }

    private void assertBalance(long total, long reserved) {
        var balance = tx(() -> ledger.balance(farm));
        assertThat(balance.totalVnd()).isEqualTo(total);
        assertThat(balance.reservedVnd()).isEqualTo(reserved);
        assertThat(balance.availableVnd()).isEqualTo(total - reserved);
        assertThat(jdbc.queryForObject("SELECT coalesce(sum(delta_vnd),0) FROM subscription_credit_journal WHERE farm_id=?",
                Long.class, farm)).isEqualTo(total);
    }

    private long journalCount() {
        return jdbc.queryForObject("SELECT count(*) FROM subscription_credit_journal WHERE farm_id=?", Long.class, farm);
    }

    private UUID term(UUID targetFarm) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO farm_entitlement_terms(id,farm_id,service_plan_id,effective_at,expires_at,policy_origin)
                SELECT ?,?,id,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP+INTERVAL '30 days','LEGACY_COMPAT'
                FROM service_plans ORDER BY id LIMIT 1
                """, id, targetFarm);
        return id;
    }

    private <T> T tx(Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }
}
