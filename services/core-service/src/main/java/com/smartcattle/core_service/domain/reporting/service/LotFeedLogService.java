package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.FeedLogItem;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.LotFeedLogsResponse;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.WeighRound;
import com.smartcattle.core_service.domain.reporting.repository.LotFeedLogRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

@Service
@RequiredArgsConstructor
public class LotFeedLogService {
    private final FarmCommandGuard guard;
    private final OperationsClock clock;
    private final LotFeedLogRepository repository;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LotFeedLogsResponse feedLogs(UUID farm, UUID batchId, LocalDateTime from, LocalDateTime to,
                                        LocalDateTime fcrFrom, LocalDateTime fcrTo, boolean includeVoided) {
        guard.authorize(farm, true);
        LocalDate startDate = repository.requireBatchStartDate(farm, batchId);
        LocalDateTime resolvedFrom = from != null ? from : startDate.atStartOfDay();
        LocalDateTime resolvedTo = to != null ? to : clock.now();
        valid(resolvedFrom.isBefore(resolvedTo)
                        && Duration.between(resolvedFrom, resolvedTo).compareTo(Duration.ofDays(366)) <= 0,
                "Feed log period must be [from, to) and at most 366 days");
        // The FCR period defaults to the listed period; it marks which rows the ratio counts.
        LocalDateTime windowFrom = fcrFrom != null ? fcrFrom : resolvedFrom;
        LocalDateTime windowTo = fcrTo != null ? fcrTo : resolvedTo;
        valid(windowFrom.isBefore(windowTo), "FCR period must be [fcrFrom, fcrTo)");
        List<FeedLogItem> items = repository.listFeedLogs(farm, batchId, resolvedFrom, resolvedTo,
                windowFrom, windowTo, includeVoided);
        return new LotFeedLogsResponse(batchId, resolvedFrom, resolvedTo, windowFrom, windowTo, items,
                repository.summarizeByFeedType(items));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<WeighRound> weighRounds(UUID farm, UUID batchId) {
        guard.authorize(farm, true);
        return repository.weighRounds(farm, batchId);
    }
}
