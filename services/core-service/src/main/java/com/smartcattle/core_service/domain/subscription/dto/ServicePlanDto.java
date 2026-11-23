package com.smartcattle.core_service.domain.subscription.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record ServicePlanDto(UUID id, String code, String name, BigDecimal price,
                             String currency, Integer billingPeriodMonths, boolean defaultPlan,
                             List<Object> features, Map<String, Object> limits, long version) {
}
