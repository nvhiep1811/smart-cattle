package com.smartcattle.core_service.domain.subscription.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record ActiveSubscriptionDto(UUID id, UUID farmId, UUID planId, String planCode,
        String planName, Instant startedAt, Instant expiresAt, boolean autoRenew,
        BigDecimal contractedPriceVnd, Integer contractedBillingPeriodMonths, Instant renewalOpensAt) { }
