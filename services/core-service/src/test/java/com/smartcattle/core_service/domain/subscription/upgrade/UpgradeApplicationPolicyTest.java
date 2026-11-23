package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UpgradeApplicationPolicyTest {
    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-01-31T00:00:00Z");
    private static final Instant QUOTED = Instant.parse("2026-01-16T00:00:00Z");
    private static final Instant DEADLINE = QUOTED.plusSeconds(900);
    private final UpgradeApplicationPolicy policy = new UpgradeApplicationPolicy();

    @Test void sameTermKeepsItsEndAndRecognizedRemainingValue() {
        var result = policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000), 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(60)), QUOTED.plusSeconds(60));
        assertThat(result.startsAt()).isEqualTo(QUOTED.plusSeconds(60));
        assertThat(result.endsAt()).isEqualTo(END);
        assertThat(result.recognizedServiceVnd()).isEqualTo(10000);
        assertThat(result.delayCreditVnd()).isZero();
    }

    @Test void delayRefundIsOnlyLostPremiumServiceNotTheWholeDelayedTargetCost() {
        // One and a half days delay: target remaining9000, old4500; premium due4500, paid5000.
        Instant applied = QUOTED.plusSeconds(36 * 3600);
        var result = policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000), 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(60)), applied);
        assertThat(result.recognizedServiceVnd()).isEqualTo(9000);
        assertThat(result.delayCreditVnd()).isEqualTo(500);
        assertThat(result.endsAt()).isEqualTo(END);
    }

    @Test void missingOrLatePaymentTimeCannotBeReplacedWithWorkerTime() {
        var quote = quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000);
        assertReconciliation(() -> policy.evaluate(quote, 20000, null, QUOTED.plusSeconds(20)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(null), QUOTED.plusSeconds(20)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(DEADLINE), DEADLINE.plusSeconds(1)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(DEADLINE.plusSeconds(1)), DEADLINE.plusSeconds(2)));
    }

    @Test void providerTimeBeforeQuoteOrAfterApplicationDoesNotProveThisPurchase() {
        var quote = quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000);
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.minusSeconds(1)), QUOTED.plusSeconds(60)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(61)), QUOTED.plusSeconds(60)));
    }

    @Test void aTimelyPaymentAppliedAfterTermEndRequiresReconciliation() {
        assertReconciliation(() -> policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000), 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(1)), END));
    }

    @Test void aNewFullTermStartsWhenAppliedNotWhenWorkerShouldHaveRun() {
        Instant applied = Instant.parse("2026-01-31T17:00:00Z"); // February1 midnight, VN billing calendar.
        var result = policy.evaluate(quote(UpgradeQuoteDto.Mode.NEW_TERM, 15000), 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(1)), applied);
        assertThat(result.startsAt()).isEqualTo(applied);
        assertThat(result.endsAt()).isEqualTo(Instant.parse("2026-02-28T17:00:00Z"));
        assertThat(result.recognizedServiceVnd()).isEqualTo(20000);
        assertThat(result.delayCreditVnd()).isZero();
    }

    @Test void creditOnlyAcceptanceIsExplicitAndDoesNotFabricateAPayment() {
        var quote = quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 0);
        var result = policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.UserAcceptance(QUOTED.plusSeconds(2)), QUOTED.plusSeconds(2));
        assertThat(result.endsAt()).isEqualTo(END);
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(2)), QUOTED.plusSeconds(2)));
    }

    @Test void internalAcceptanceCannotStandInForUnpaidCashOrBeReplayedAfterExpiry() {
        assertReconciliation(() -> policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000), 20000,
                new UpgradeApplicationPolicy.UserAcceptance(QUOTED.plusSeconds(2)), QUOTED.plusSeconds(2)));
        assertReconciliation(() -> policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 0), 20000,
                new UpgradeApplicationPolicy.UserAcceptance(QUOTED.plusSeconds(2)), DEADLINE));
    }

    @Test void expiredCancelledOrReconciliationQuotesCannotGrantService() {
        for (String status : List.of("EXPIRED", "CANCELLED", "REQUIRES_RECONCILIATION", "APPLIED")) {
            assertReconciliation(() -> policy.evaluate(quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000).withStatus(status), 20000,
                    new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(1)), QUOTED.plusSeconds(2)));
        }
    }

    @Test void invalidFrozenTargetPriceOrApplicationTimeRequiresReconciliation() {
        var quote = quote(UpgradeQuoteDto.Mode.KEEP_EXPIRY, 5000);
        assertReconciliation(() -> policy.evaluate(quote, 30000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(1)), QUOTED.plusSeconds(2)));
        assertReconciliation(() -> policy.evaluate(quote, 0,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED.plusSeconds(1)), QUOTED.plusSeconds(2)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED), QUOTED.minusSeconds(1)));
        assertReconciliation(() -> policy.evaluate(quote, 20000,
                new UpgradeApplicationPolicy.ObservedPayment(QUOTED), null));
    }

    private UpgradeQuoteDto quote(UpgradeQuoteDto.Mode mode, long cash) {
        long cost = mode == UpgradeQuoteDto.Mode.KEEP_EXPIRY ? 10000 : 20000;
        return new UpgradeQuoteDto(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 0, 1, mode, cost, 5000,
                Math.max(0, cost - 5000 - cash), cash, 0, QUOTED, DEADLINE,
                mode == UpgradeQuoteDto.Mode.KEEP_EXPIRY ? END : null, 1, cash == 0 ? "PREPARED" : "CHECKOUT",
                List.of(new UpgradeQuoteDto.SourceCredit(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), START, END, 10000, 5000, START)));
    }

    private void assertReconciliation(Runnable action) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(AppException.class,
                error -> assertThat(error.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
    }
}
