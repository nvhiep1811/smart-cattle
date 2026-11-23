package com.smartcattle.core_service.domain.subscription.upgrade;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/** Pure timing/accounting rule, NOT proof of payment, identity, source freshness or authorization. */
final class UpgradeApplicationPolicy {
    private static final ZoneId BILLING_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private final UpgradeProration arithmetic = new UpgradeProration();

    sealed interface FundingTime permits ObservedPayment, UserAcceptance { Instant at(); }
    /** Construct only from authenticated provider evidence; browser/worker time is not evidence. */
    record ObservedPayment(Instant at) implements FundingTime { }
    /** Used after fresh authenticated acceptance under the farm lock, only when cash due is zero. */
    record UserAcceptance(Instant at) implements FundingTime { }
    record Application(Instant startsAt, Instant endsAt, long recognizedServiceVnd, long delayCreditVnd) { }

    Application evaluate(UpgradeQuoteDto quote, long frozenTargetPriceVnd, FundingTime funding, Instant appliedAt) {
        if (quote == null || quote.mode() == null || funding == null || funding.at() == null || appliedAt == null
                || quote.quotedAt() == null || quote.paymentDeadline() == null || quote.termMonths() < 1
                || frozenTargetPriceVnd <= 0 || quote.cashDueVnd() < 0 || quote.existingCreditReservedVnd() < 0
                || quote.generatedCreditVnd() < 0 || quote.targetCostVnd() < 0
                || !quote.paymentDeadline().isAfter(quote.quotedAt())
                || funding.at().isBefore(quote.quotedAt()) || !funding.at().isBefore(quote.paymentDeadline())
                || appliedAt.isBefore(funding.at())) throw reconciliation();
        if (funding instanceof ObservedPayment
                ? quote.cashDueVnd() == 0 || !"CHECKOUT".equals(quote.status())
                : quote.cashDueVnd() != 0 || !"PREPARED".equals(quote.status()) || !appliedAt.isBefore(quote.paymentDeadline())) {
            throw reconciliation();
        }
        try {
            var segments = quote.sources().stream().map(source -> new UpgradeProration.PaidSegment(
                    source.termId(), source.startsAt(), source.endsAt(), source.recognizedVnd())).toList();
            if (segments.isEmpty() || arithmetic.unusedValue(segments, quote.quotedAt()) != quote.generatedCreditVnd()
                    || Math.addExact(Math.addExact(Math.min(quote.targetCostVnd(), quote.generatedCreditVnd()),
                    quote.existingCreditReservedVnd()), quote.cashDueVnd()) != quote.targetCostVnd()) throw reconciliation();
            if (quote.mode() == UpgradeQuoteDto.Mode.NEW_TERM) {
                if (quote.fixedTermEnd() != null || quote.targetCostVnd() != frozenTargetPriceVnd) throw reconciliation();
                return new Application(appliedAt, appliedAt.atZone(BILLING_ZONE).plusMonths(quote.termMonths()).toInstant(),
                        frozenTargetPriceVnd, 0);
            }
            if (segments.size() != 1 || quote.fixedTermEnd() == null || !quote.fixedTermEnd().isAfter(appliedAt)
                    || !quote.fixedTermEnd().equals(segments.getFirst().end())) throw reconciliation();
            var source = segments.getFirst();
            Instant pricingStart = quote.sources().getFirst().pricingStartsAt();
            if (pricingStart == null || pricingStart.isAfter(source.start())) throw reconciliation();
            var target = List.of(new UpgradeProration.PaidSegment(source.id(), pricingStart, source.end(), frozenTargetPriceVnd));
            if (arithmetic.unusedValue(target, quote.quotedAt()) != quote.targetCostVnd()) throw reconciliation();
            long targetRemaining = arithmetic.unusedValue(target, appliedAt);
            long oldRemaining = arithmetic.unusedValue(segments, appliedAt);
            long quotedPremium = Math.max(0, quote.targetCostVnd() - quote.generatedCreditVnd());
            long actualPremium = Math.max(0, targetRemaining - oldRemaining);
            // Do not charge additional money or claw back the frozen surplus when catalog upgrade price is lower.
            long delayCredit = Math.max(0, quotedPremium - actualPremium);
            return new Application(appliedAt, quote.fixedTermEnd(), targetRemaining, delayCredit);
        } catch (ArithmeticException | IllegalArgumentException | DateTimeException invalidBasis) {
            throw reconciliation();
        }
    }

    private static AppException reconciliation() {
        return new AppException(ErrorCode.CONFLICT, "Upgrade application requires payment reconciliation");
    }
}
