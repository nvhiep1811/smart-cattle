package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.HistoryEntry;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.HistoryRow;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A task's history (design: App hiện trường · Nộp việc, màn việc): every hand-in and every decision on it, newest first,
 * numbered by hand-in so "Nộp lần 2" and the return before it read as one run. The owner reads any task of the farm, a
 * worker only work given to them or shared with them (another's is not found, as for its photos).
 */
@Service
@RequiredArgsConstructor
public class TaskHistoryService {
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;

    @Transactional(readOnly = true)
    public List<HistoryEntry> history(UUID farm, UUID task) {
        guard.authorize(farm, false);
        var ref = repo.task(farm, task).orElseThrow(TaskHistoryService::notFound);
        if (tenant.getRole() != FarmRole.FARM_OWNER && !ref.doneBy(tenant.getMembershipId())) throw notFound();
        var out = new ArrayList<HistoryEntry>();
        int attempt = 0;
        for (HistoryRow r : repo.history(farm, task)) {
            if ("HAND_IN".equals(r.event())) attempt++;
            out.add(new HistoryEntry(r.event(), Math.max(attempt, 1), r.actorName(), r.note(), r.submitted(), r.at()));
        }
        return out.reversed();
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
