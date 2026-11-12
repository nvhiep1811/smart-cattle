package com.smartcattle.core_service.domain.subscription.upgrade;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.UUID;

public record UpgradeQuoteRequest(@NotNull UUID targetPlanId, @NotNull @PositiveOrZero Long expectedPlanVersion) { }
