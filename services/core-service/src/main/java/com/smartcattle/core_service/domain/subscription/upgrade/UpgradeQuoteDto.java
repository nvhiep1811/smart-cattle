package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Money is integral VND. NEW_TERM dates start at actual activation; fixedTermEnd is then null. */
public record UpgradeQuoteDto(UUID id, UUID farmId, UUID targetPlanId, long planVersion, long policyRevision,
        Mode mode, long targetCostVnd, long generatedCreditVnd, long existingCreditReservedVnd,
        long cashDueVnd, long creditBalanceAfterVnd, Instant quotedAt, Instant paymentDeadline,
        Instant fixedTermEnd, int termMonths, String status, List<SourceCredit> sources) {
    public enum Mode { KEEP_EXPIRY, NEW_TERM }
    public record SourceCredit(UUID termId, UUID sourceOrderId, UUID planId, Instant startsAt, Instant endsAt,
                               long recognizedVnd, long unusedVnd, Instant pricingStartsAt) { }

    public UpgradeQuoteDto { sources = List.copyOf(sources); }

    UpgradeQuoteDto withStatus(String next) {
        return new UpgradeQuoteDto(id, farmId, targetPlanId, planVersion, policyRevision, mode, targetCostVnd,
                generatedCreditVnd, existingCreditReservedVnd, cashDueVnd, creditBalanceAfterVnd, quotedAt,
                paymentDeadline, fixedTermEnd, termMonths, next, sources);
    }
}
