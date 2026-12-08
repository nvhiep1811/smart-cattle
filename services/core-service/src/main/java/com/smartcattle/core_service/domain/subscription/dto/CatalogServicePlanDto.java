package com.smartcattle.core_service.domain.subscription.dto;

import com.smartcattle.core_service.domain.subscription.pricing.PlanFormula;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Public formula catalog. Purchased orders retain their own offer and policy snapshots. */
public record CatalogServicePlanDto(UUID id, String code, String name, BigDecimal price, String currency,
        Integer billingPeriodMonths, boolean defaultPlan, List<Object> features, long version,
        boolean purchasable, PlanFormula formula, int minCows) {}
