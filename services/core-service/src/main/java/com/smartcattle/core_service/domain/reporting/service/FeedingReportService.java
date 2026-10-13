package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.domain.reporting.repository.FeedingReportRepository;

import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.reporting.dto.FeedingReportDtos.Report;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class FeedingReportService {
    private final CattleCommandGuard guard;
    private final FeedingReportRepository reports;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(UUID farm, LocalDate from, LocalDate to, int page, int size) {
        guard.authorize(farm, true);
        valid(from != null && to != null && from.isBefore(to) && ChronoUnit.DAYS.between(from, to) <= 366,
                "Report period must be [from,to) and at most 366 days");
        PageResponse.validate(page, size);
        return reports.snapshot(farm, from, to, page, size);
    }
}
