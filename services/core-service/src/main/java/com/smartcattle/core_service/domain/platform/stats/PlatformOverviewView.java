package com.smartcattle.core_service.domain.platform.stats;

import java.time.LocalDate;
import java.util.List;

/**
 * The console's platform overview for [from, to) (Vietnam calendar dates). Counts are live; revenue is the gross VND
 * of APPLIED subscription settlements by their application time (no farm sales), month by month across the window.
 * MRR sums the contracted monthly price (contracted_price_vnd / contracted_billing_period_months, falling back to
 * current catalog price only on legacy rows without a snapshot) of every ACTIVE, unexpired paid subscription.
 */
public record PlatformOverviewView(
        LocalDate from, LocalDate to,
        long totalFarms, long newFarms, long activeFarms, long suspendedFarms,
        long totalAccounts, long newAccounts, long ownerAccounts, long workerAccounts, long disabledAccounts,
        long customerAccounts, long newCustomerAccounts, long customerOwnerAccounts,
        long customerWorkerAccounts, long unassignedAccounts, long disabledCustomerAccounts,
        long payingFarms, long freeFarms, long mrrVnd,
        long revenueVnd, long ytdRevenueVnd, long ytdPaidCount, long prevMonthMtdRevenueVnd,
        List<Month> revenueByMonth, List<Plan> farmsByPlan,
        long pendingOrders, long reconciliationOrders) {

    /** {@code month} is yyyy-MM. */
    public record Month(String month, long amountVnd, long paidCount) { }

    /** Farms on each plan through their ACTIVE subscription; farms without one are left out. */
    public record Plan(String planCode, String planName, boolean paid, long farms) { }
}
