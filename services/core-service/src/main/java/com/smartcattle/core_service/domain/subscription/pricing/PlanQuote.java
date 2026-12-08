package com.smartcattle.core_service.domain.subscription.pricing;

public record PlanQuote(int cows, long priceVnd, int staffSeats, int farms,
        Long aiVisionMonthly, Long aiAgentMonthly, boolean fcrReport, boolean lotProfit) {}
