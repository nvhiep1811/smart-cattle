package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.fcr.FcrPolicy;
import com.smartcattle.core_service.domain.operations.fcr.FcrService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.reporting.dto.FatteningSummaryDtos.Summary;
import com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos.Report;
import com.smartcattle.core_service.domain.reporting.dto.ScopedFinancialDtos.Scope;
import com.smartcattle.core_service.domain.reporting.repository.FatteningSummaryRepository;
import com.smartcattle.core_service.domain.reporting.repository.ScopedFinancialRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class FatteningSummaryService {
    private final FarmCommandGuard guard;
    private final OperationsClock clock;
    private final FcrService fcr;
    private final ScopedFinancialRepository financial;
    private final FatteningSummaryRepository repository;
    private final com.smartcattle.core_service.domain.operations.fcr.FcrCloseService closes;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(UUID farm, UUID batchId, LocalDateTime from, LocalDateTime to) {
        guard.authorize(farm, true);
        valid(batchId != null && from != null && to != null && from.isBefore(to)
                        && Duration.between(from, to).compareTo(Duration.ofDays(366)) <= 0
                        && !to.isAfter(clock.now()),
                "Fattening summary requires a batchId and a closed historical period of at most 366 days");
        FcrPolicy.Result fcrResult = fcr.evaluate(farm, batchId, from, to);
        LocalDate financialFrom = from.toLocalDate();
        LocalDate financialTo = to.toLocalTime().equals(LocalTime.MIDNIGHT)
                ? to.toLocalDate()
                : to.toLocalDate().plusDays(1);
        Report financialReport = financial.report(farm, Scope.PRODUCTION_BATCH, batchId, financialFrom, financialTo);
        Summary summary = repository.buildSummary(farm, batchId, from, to, financialFrom, financialTo, fcrResult, financialReport);
        return closes.closed(farm, batchId, from, to)
                .map(c -> summary.withClose(c.close(), c.lateChanges()))
                .orElse(summary);
    }
}
