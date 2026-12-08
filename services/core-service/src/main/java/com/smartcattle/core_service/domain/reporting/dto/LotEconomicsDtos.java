package com.smartcattle.core_service.domain.reporting.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * A lot's numbers cow by cow, for its profit (Mô phỏng lãi): what each cow cost, weighed, cost to keep and sold for.
 * A live lot is simulated from them on the page; a sold lot reads as it was. Money in VND, local business dates.
 */
public final class LotEconomicsDtos {
    private LotEconomicsDtos() {}

    /**
     * One cow while in the lot. status: ACTIVE, SOLD or EXITED (died, culled). adgKgPerDay: its own gain from its
     * weighings in the lot (intake weight included), null with fewer than two. directCost: its own expenses (medicine,
     * treatment), the purchase not included; sharedCost: its part of the lot's expenses, split equally among the cows
     * in the lot on each expense's day. healthCases: cases opened while in the lot, a cow found not sick not counted.
     */
    public record CowEconomics(UUID cattleId, String code, String status, LocalDate joinedOn, LocalDate leftOn,
            LocalDate intakeDate, BigDecimal intakeWeightKg, BigDecimal purchasePrice, BigDecimal lastWeightKg,
            LocalDate lastWeighedOn, BigDecimal adgKgPerDay, int weighIns, LocalDate soldOn, BigDecimal saleWeightKg,
            BigDecimal salePricePerKg, BigDecimal saleAmount, LocalDate exitedOn, String exitType, BigDecimal directCost,
            BigDecimal sharedCost, int healthCases, LocalDate bornOn) {}

    public record HerdCow(UUID cattleId, String code, String status, LocalDate joinedOn, LocalDate leftOn,
            LocalDate intakeDate, BigDecimal intakeWeightKg, BigDecimal lastWeightKg, LocalDate lastWeighedOn,
            BigDecimal adgKgPerDay, int weighIns, LocalDate soldOn, BigDecimal saleWeightKg, LocalDate exitedOn,
            String exitType, int healthCases, LocalDate bornOn) {}

    public record LotHerd(List<HerdCow> cows) {}

    /** What a lot's cows sold at: the latest sale day, heads, mean weight and price per kg (amount ÷ kg). */
    public record PricePoint(UUID lotId, String lotName, LocalDate soldOn, int heads, BigDecimal avgWeightKg,
            BigDecimal avgPricePerKg) {}

    /**
     * The lot and its cows. planFeedPerHeadDay: the feed its care plan gives a head a day from today to its end, at the
     * feeds' reference prices (null without a plan naming feeds). priceHistory: the farm's sales by lot, latest first.
     */
    public record LotEconomics(UUID lotId, String lotName, String status, LocalDate startDate,
            LocalDate expectedEndDate, LocalDate today, Integer planLengthDays, BigDecimal planFeedPerHeadDay,
            List<CowEconomics> cows, List<PricePoint> priceHistory, BigDecimal feedKg) {}
}
