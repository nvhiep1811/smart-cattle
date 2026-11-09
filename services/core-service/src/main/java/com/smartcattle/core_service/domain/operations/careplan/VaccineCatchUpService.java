package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTargetService;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUp;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.CatchUpAssign;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tiêm bù, as large farms do it: a cow being handled for sickness is not vaccinated with its lot; its dose is held, not
 * dropped, and falls due once its case closes well (VaccineDeferrals). The owner hands out the doses due of one vaccine
 * as one task, naming the cows.
 */
@Service
@RequiredArgsConstructor
public class VaccineCatchUpService {
    private final FarmCommandGuard guard;
    private final VaccineCatchUpRepository repo;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final TaskTargetService targets;

    @Transactional(readOnly = true)
    public List<CatchUp> due(UUID farm, LocalDate date) {
        guard.authorize(farm, true);
        return repo.due(farm, date);
    }

    @Transactional
    public List<CatchUp> assign(UUID farm, String key, CatchUpAssign r) {
        return List.of(guard.execute(farm, true, "POST", "/care-plans/catch-up/assign", key, r, CatchUp[].class, () -> {
            if (new HashSet<>(r.ids()).size() != r.ids().size()) throw new AppException(ErrorCode.INVALID_INPUT, "A dose is listed twice");
            var open = repo.due(farm, r.at().toLocalDate()).stream().filter(c -> r.ids().contains(c.id())).toList();
            if (open.size() != r.ids().size()) throw new AppException(ErrorCode.CONFLICT, "A dose is not due then or is already handed out");
            if (open.stream().anyMatch(c -> c.workTaskId() != null))
                throw new AppException(ErrorCode.CONFLICT, "A dose is already handed out");
            var first = open.getFirst();
            if (open.stream().anyMatch(c -> !c.title().equals(first.title())))
                throw new AppException(ErrorCode.INVALID_INPUT, "One task gives one vaccine");
            int minutes = Math.max(15, 5 * open.size());
            String dose = first.quantity() == null ? "" : " · " + first.quantity().stripTrailingZeros().toPlainString()
                    + " " + (first.unit() == null ? "" : first.unit()).trim();
            String note = String.join(", ", open.stream().map(CatchUp::cattleCode).toList())
                    + (first.itemName() == null ? "" : " · " + first.itemName()) + dose;
            var end = r.at().plusMinutes(minutes);
            var task = work.create(farm, "catch-up:" + key,
                    new CreateRequest("Tiêm bù · " + first.title(), note, r.at(), end, Priority.NORMAL, r.membershipId(), end));
            acceptance.attachCatchUp(farm, task.id());
            targets.name(farm, task.id(), open.stream().map(CatchUp::cattleId).toList());
            repo.assign(farm, r.ids(), task.id());
            return repo.rows(farm, r.ids()).toArray(CatchUp[]::new);
        }));
    }
}
