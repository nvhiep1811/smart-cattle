package com.smartcattle.core_service.domain.reporting.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.FeedLogItem;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.LotFeedLogsResponse;
import com.smartcattle.core_service.domain.reporting.dto.LotFeedLogDtos.Punctuality;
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
                repository.summarizeByFeedType(items), punctuality(items));
    }

    /** A feeding this close to its meal is on time. */
    public static final int ON_TIME_MINUTES = 30;
    /** A hand-in received this long after the work was done waited for signal. */
    public static final int SENT_LATER_MINUTES = 15;

    static Punctuality punctuality(List<FeedLogItem> items) {
        int meals = 0, onTime = 0, late = 0, early = 0, sentLater = 0;
        for (FeedLogItem item : items) {
            if (!item.inFcrWindow() || !"ACTIVE".equals(item.status()) || item.workTaskId() == null) continue;
            if (item.receivedAt() != null
                    && Duration.between(item.fedAt(), item.receivedAt()).toMinutes() > SENT_LATER_MINUTES) sentLater++;
            if (item.lateMinutes() == null) continue;
            meals++;
            if (Math.abs(item.lateMinutes()) <= ON_TIME_MINUTES) onTime++;
            else if (item.lateMinutes() > 0) late++;
            else early++;
        }
        return new Punctuality(ON_TIME_MINUTES, SENT_LATER_MINUTES, meals, onTime, late, early, sentLater);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<WeighRound> weighRounds(UUID farm, UUID batchId) {
        guard.authorize(farm, true);
        return repository.weighRounds(farm, batchId);
    }
}
