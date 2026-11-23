package com.smartcattle.core_service.domain.platform.stats;

import java.time.LocalDate;
import java.util.List;

/**
 * The console's platform overview for [from, to) (Vietnam calendar dates). Counts are live; revenue is the gross VND
 * of APPLIED subscription settlements by their application time (no farm sales), month by month across the window.
 * MRR sums the monthly price (price / billing period) of every ACTIVE, unexpired subscription on a paid plan.
 */
public record PlatformOverviewView(
        LocalDate from, LocalDate to,
        long totalFarms, long newFarms, long activeFarms, long suspendedFarms,
        long totalAccounts, long newAccounts, long ownerAccounts, long workerAccounts, long disabledAccounts,
        long payingFarms, long freeFarms, long mrrVnd,
        long revenueVnd, List<Month> revenueByMonth, List<Plan> farmsByPlan,
        long pendingOrders, long reconciliationOrders) {

    /** {@code month} is yyyy-MM. */
    public record Month(String month, long amountVnd) { }

    /** Farms on each plan through their ACTIVE subscription; farms without one are left out. */
    public record Plan(String planCode, String planName, boolean paid, long farms) { }
}
