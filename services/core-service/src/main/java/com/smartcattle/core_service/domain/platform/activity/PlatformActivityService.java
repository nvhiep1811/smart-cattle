package com.smartcattle.core_service.domain.platform.activity;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.AccountActivityDay;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.ActivityStats;
import com.smartcattle.core_service.domain.platform.activity.PlatformActivityViews.FarmUsage;
import com.smartcattle.core_service.domain.platform.farm.PlatformFarmNotFoundException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@PreAuthorize("hasRole('SUPER_ADMIN')")
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class PlatformActivityService {
    static final int MAX_DAYS = 371;
    static final int MAX_WINDOW_DAYS = 92;
    private final PlatformActivityRepository repository;
    private final PlatformTime time;

    /** The account's active days over the last {@code days} business days, today included. */
    public List<AccountActivityDay> account(UUID id, int days) {
        if (days < 1 || days > MAX_DAYS) throw new AppException(ErrorCode.INVALID_INPUT);
        if (!repository.accountExists(id)) throw new AppException(ErrorCode.USER_NOT_FOUND);
        return repository.accountDays(id, time.today().minusDays(days - 1L));
    }

    /** Platform use over [from, to) business days; at most 92 days. */
    public ActivityStats stats(LocalDate from, LocalDate to) {
        if (from == null || to == null || !from.isBefore(to)
                || ChronoUnit.DAYS.between(from, to) > MAX_WINDOW_DAYS) {
            throw new AppException(ErrorCode.INVALID_INPUT);
        }
        Instant start = time.startOf(from);
        Instant end = time.startOf(to);
        return new ActivityStats(from, to, repository.activeAccounts(from, to), repository.channels(from, to),
                repository.days(from, to), repository.hours(from, to), repository.funnel(start, end),
                repository.allTimeFunnel(), repository.stalledInWindow(start, end), repository.stalledAll(),
                repository.storage(start, end), repository.email(start, end), repository.topFarms(start, end));
    }

    /**
     * One farm's successful AI operations this business month (the same source as the platform's top farms, so the
     * two never disagree), stored files and members active in the last 7 days.
     */
    public FarmUsage farm(UUID id) {
        if (!repository.farmExists(id)) throw new PlatformFarmNotFoundException();
        LocalDate month = time.today().withDayOfMonth(1);
        Instant monthStart = time.startOf(month);
        Instant monthEnd = time.startOf(month.plusMonths(1));
        return repository.farmUsage(id, monthStart, monthEnd, time.today().minusDays(6));
    }
}
