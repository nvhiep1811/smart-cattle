package com.smartcattle.core_service.domain.platform.stats;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.platform.stats.PlatformOverviewRepository.RevenueTotal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
public class PlatformOverviewService {
    private static final ZoneId ZONE = ZoneId.of(PlatformOverviewRepository.ZONE);
    private static final RevenueTotal ZERO_REVENUE = new RevenueTotal(0L, 0L);
    private final PlatformOverviewRepository repository;

    /** [from, to) in Vietnam dates, at most 366 days; both absent means the six months to the end of this month. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PlatformOverviewView get(LocalDate from, LocalDate to) {
        ZonedDateTime nowVn = ZonedDateTime.now(ZONE);
        if (from == null && to == null) {
            YearMonth now = YearMonth.from(nowVn);
            from = now.minusMonths(5).atDay(1);
            to = now.plusMonths(1).atDay(1);
        } else if (from == null || to == null || !from.isBefore(to) || ChronoUnit.DAYS.between(from, to) > 366) {
            throw new AppException(ErrorCode.INVALID_INPUT, "Invalid overview window");
        }
        Instant start = from.atStartOfDay(ZONE).toInstant();
        Instant end = to.atStartOfDay(ZONE).toInstant();
        var counts = repository.counts(start, end);
        var money = repository.revenueByMonth(start, end);
        List<PlatformOverviewView.Month> months = new ArrayList<>();
        long revenue = 0;
        for (YearMonth m = YearMonth.from(from); m.atDay(1).isBefore(to); m = m.plusMonths(1)) {
            RevenueTotal bucket = money.getOrDefault(m.toString(), ZERO_REVENUE);
            revenue += bucket.amountVnd();
            months.add(new PlatformOverviewView.Month(m.toString(), bucket.amountVnd(), bucket.paidCount()));
        }

        // Full calendar-year revenue (Vietnam time) so "Đã thu 2026" never drops Jan-Jun when viewing a 6-month window.
        Instant yearStart = LocalDate.of(nowVn.getYear(), 1, 1).atStartOfDay(ZONE).toInstant();
        Instant yearEnd = LocalDate.of(nowVn.getYear() + 1, 1, 1).atStartOfDay(ZONE).toInstant();
        RevenueTotal ytd = repository.revenueSummary(yearStart, yearEnd);

        // Same-elapsed-days window in the prior calendar month for apples-to-apples MTD comparison.
        ZonedDateTime thisMonthStart = nowVn.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS);
        ZonedDateTime prevMonthStart = thisMonthStart.minusMonths(1);
        Duration elapsedInMonth = Duration.between(thisMonthStart, nowVn);
        Instant prevMtdEnd = prevMonthStart.plus(elapsedInMonth).toInstant();
        Instant prevMonthCap = thisMonthStart.toInstant();
        if (prevMtdEnd.isAfter(prevMonthCap)) {
            prevMtdEnd = prevMonthCap;
        }
        RevenueTotal prevMtd = repository.revenueSummary(prevMonthStart.toInstant(), prevMtdEnd);

        long total = counts.get("total_farms");
        long paying = counts.get("paying_farms");
        return new PlatformOverviewView(from, to, total, counts.get("new_farms"), counts.get("active_farms"),
                counts.get("suspended_farms"), counts.get("total_accounts"), counts.get("new_accounts"),
                counts.get("owner_accounts"), counts.get("worker_accounts"), counts.get("disabled_accounts"),
                counts.get("customer_accounts"), counts.get("new_customer_accounts"),
                counts.get("customer_owner_accounts"), counts.get("customer_worker_accounts"),
                counts.get("unassigned_accounts"), counts.get("disabled_customer_accounts"),
                paying, Math.max(0, total - paying), counts.get("mrr_vnd"), revenue,
                ytd.amountVnd(), ytd.paidCount(), prevMtd.amountVnd(),
                months, repository.farmsByPlan(), counts.get("pending_orders"), counts.get("reconciliation_orders"));
    }
}
