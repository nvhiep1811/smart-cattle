package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Keeper;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.LotKeeping;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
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

    /**
     * New keepers from a date. Bàn giao lô calls it inside its one transaction (the lot's work moves there); the rules
     * are checked first by {@link #check}.
     */
    @Transactional
    public List<Keeper> set(UUID farm, UUID batch, KeepersRequest r) {
        UUID actor = guard.lock(farm, true);
        check(farm, batch, r);
        repo.replaceFrom(farm, batch, r.membershipIds(), r.fromDate(), actor);
        return repo.list(farm, batch);
    }

    /**
     * The keeper rules, nothing written (a preview asks them too): a running lot (#34), one or two of the farm's field
     * workers named once, from today on, and none of them keeping another running lot then (#1, KEEPER_TAKEN).
     */
    @Transactional(readOnly = true)
    public void check(UUID farm, UUID batch, KeepersRequest r) {
        guard.authorize(farm, true);
        found(farm, batch);
        if (!repo.running(farm, batch)) throw new AppException(ErrorCode.CONFLICT, "A finished lot keeps who it had");
        var members = r.membershipIds().stream().distinct().toList();
        if (members.size() != r.membershipIds().size()) throw invalid("Each keeper is named once");
        if (repo.fieldWorkers(farm, members) != members.size()) throw invalid("Keepers are the farm's active field workers");
        if (r.fromDate().isBefore(clock.now().toLocalDate())) throw invalid("Keepers change from today on");
        var taken = repo.keptElsewhere(farm, members, batch, r.fromDate());
        if (!taken.isEmpty()) throw new AppException(ErrorCode.KEEPER_TAKEN, "Already keeps the lot " + taken.getFirst().lotName());
    }

    /** Of these workers, those keeping no other running lot from the day on (a new lot's keepers, #38). */
    @Transactional(readOnly = true)
    public List<UUID> free(UUID farm, UUID batch, List<UUID> members, LocalDate from) {
        var taken = repo.keptElsewhere(farm, members, batch, from).stream().map(LotKeeping::membershipId).toList();
        return members.stream().filter(m -> !taken.contains(m)).toList();
    }

    /** Owner: who keeps each running lot from today on, for the keeper picker (one worker, one lot). */
    @Transactional(readOnly = true)
    public List<LotKeeping> keeping(UUID farm) {
        guard.authorize(farm, true);
        return repo.running(farm, clock.now().toLocalDate());
    }

    private void found(UUID farm, UUID batch) {
        if (!plans.batchExists(farm, batch)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }

    private static AppException invalid(String message) { return new AppException(ErrorCode.INVALID_INPUT, message); }
}
