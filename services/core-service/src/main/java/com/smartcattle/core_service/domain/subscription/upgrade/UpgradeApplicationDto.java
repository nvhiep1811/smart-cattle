package com.smartcattle.core_service.domain.subscription.upgrade;

import java.time.Instant;
import java.util.UUID;

/** Immutable service-upgrade receipt, not a provider payment record, live balance or tax invoice. */
public record UpgradeApplicationDto(UUID quoteId, UUID farmId, UUID orderId, UUID termId, UUID targetPlanId,
        String state, String fundingKind, long cashPaidVnd, long creditChargedVnd, long delayCreditVnd,
        long recognizedServiceVnd, long creditBalanceVnd, Instant effectiveAt, Instant expiresAt) { }
