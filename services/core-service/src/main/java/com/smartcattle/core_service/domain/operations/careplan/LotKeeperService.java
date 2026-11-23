package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Keeper;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Who looks after a lot (1 chuồng = 1 lô): one or two of the farm's field workers, the first the primary. The owner names
 * them from a date, today or later; the days before keep who looked after the lot then.
 */
@Service
@RequiredArgsConstructor
public class LotKeeperService {
    private final FarmCommandGuard guard;
    private final LotKeeperRepository repo;
    private final CarePlanRepository plans;
    private final OperationsClock clock;

    @Transactional(readOnly = true)
    public List<Keeper> list(UUID farm, UUID batch) {
        guard.authorize(farm, false);
        found(farm, batch);
        return repo.list(farm, batch);
    }

    @Transactional
    public List<Keeper> set(UUID farm, UUID batch, KeepersRequest r) {
        UUID actor = guard.lock(farm, true);
        found(farm, batch);
        var members = r.membershipIds().stream().distinct().toList();
        if (members.size() != r.membershipIds().size()) throw invalid("Each keeper is named once");
        if (repo.fieldWorkers(farm, members) != members.size()) throw invalid("Keepers are the farm's active field workers");
        if (r.fromDate().isBefore(clock.now().toLocalDate())) throw invalid("Keepers change from today on");
        repo.replaceFrom(farm, batch, members, r.fromDate(), actor);
        return repo.list(farm, batch);
    }

    private void found(UUID farm, UUID batch) {
        if (!plans.batchExists(farm, batch)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
}
