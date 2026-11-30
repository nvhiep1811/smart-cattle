package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.TaskPhase.Lateness;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Each task's one phase and lateness, worked out at the server's time (spec 2026-11-29-trang-thai-viec-design): what the
 * owner portal and the field app show, so they never work it out on their own. The owner reads any task of the farm, a
 * worker the tasks given to them or shared with them; the times let the field app move a task on by the clock offline.
 */
@Service
@RequiredArgsConstructor
public class TaskPhaseService {
    /** Tasks a read, as a page of the day lists holds. */
    static final int MAX = 200;
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final TaskPhaseRepository repo;
    private final OperationsClock clock;

    public record Item(UUID taskId, TaskPhase.Phase phase, LocalDateTime startsAt, LocalDateTime dueAt, Lateness lateness) { }

    public record Phases(LocalDateTime serverTime, List<Item> items) { }

    @Transactional(readOnly = true)
    public Phases phases(UUID farm, List<UUID> tasks) {
        guard.authorize(farm, false);
        if (tasks == null || tasks.isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT, "Name the tasks (ids)");
        if (tasks.size() > MAX) throw new AppException(ErrorCode.INVALID_INPUT, "At most " + MAX + " tasks a read");
        boolean owner = tenant.getRole() == FarmRole.FARM_OWNER;
        UUID me = tenant.getMembershipId();
        LocalDateTime now = clock.now();
        var items = repo.rows(farm, tasks.stream().distinct().toList()).stream()
                .filter(r -> owner || (me != null && (me.equals(r.assignee()) || r.helpers().contains(me))))
                .map(r -> {
                    var result = TaskPhase.of(r.facts(), now);
                    return new Item(r.task(), result.phase(), r.facts().startsAt(), r.facts().dueAt(), result.lateness());
                }).toList();
        return new Phases(now, items);
    }
}
