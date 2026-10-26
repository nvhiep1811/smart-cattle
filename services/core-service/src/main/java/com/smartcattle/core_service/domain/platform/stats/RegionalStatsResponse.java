package com.smartcattle.core_service.domain.platform.stats;

import java.time.Instant;
import java.util.List;

public record RegionalStatsResponse(Instant from, Instant to, List<Item> items) {
    public record Item(String code, String name, long totalFarms, long newFarms,
                       long subscriptionRevenueVnd) { }
}
