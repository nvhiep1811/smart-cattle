package com.smartcattle.core_service.domain.sales.service;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTargetService;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.sales.dto.SalePlanDtos.Item;
import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighRequest;
import com.smartcattle.core_service.domain.sales.dto.SaleWeighDtos.WeighTask;
import com.smartcattle.core_service.domain.sales.repository.SaleWeighRepository;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Phiếu xuất bán: the owner hands a sale plan's weighing to one worker, who checks each cow's ear tag and weighs it on
 * the field app (each weight is also kept as a weigh-in); the owner then sells at those weights and the final price.
 * One weighing at a time per plan; a cancelled one can be handed out again.
 */
@Service
@RequiredArgsConstructor
public class SaleWeighService {
    private static final Set<String> OPEN = Set.of("PLANNED", "PARTIALLY_SOLD");
    private static final Set<String> LIVE = Set.of("PLANNED", "IN_PROGRESS");
    /** Minutes a cow takes to find, check and weigh. */
    static final int MINUTES_A_COW = 4;

    private final FarmCommandGuard guard;
    private final SalePlanService plans;
    private final SaleWeighRepository repo;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final TaskTargetService targets;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WeighTask get(UUID farm, UUID plan) {
        guard.authorize(farm, true);
        plans.get(farm, plan);
        return repo.of(farm, plan).orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm"));
    }

    @Transactional
    public WeighTask give(UUID farm, UUID planId, String key, WeighRequest r) {
        return guard.execute(farm, true, "POST", "/sale-plans/" + planId + "/weigh-task", key, r, WeighTask.class, () -> {
            var plan = plans.get(farm, planId);
            if (!OPEN.contains(plan.status())) throw new AppException(ErrorCode.CONFLICT, "Only an open sale plan is weighed");
            if (repo.of(farm, planId).filter(t -> LIVE.contains(t.status())).isPresent())
                throw new AppException(ErrorCode.CONFLICT, "The weighing is already handed out");
            var cows = plan.items().stream().filter(i -> !"REMOVED".equals(i.preparationStatus()) && !"SOLD".equals(i.preparationStatus())
                    && "ACTIVE".equals(i.cattleStatus())).toList();
            if (cows.isEmpty()) throw new AppException(ErrorCode.INVALID_INPUT, "No cow left to weigh in this plan");
            var end = r.at().plusMinutes(Math.max(15, (long) MINUTES_A_COW * cows.size()));
            String codes = String.join(", ", cows.stream().map(Item::cattleCode).toList());
            var task = work.create(farm, "sale-weigh:" + key, new CreateRequest("Kiểm & cân xuất bán · " + cows.size() + " con",
                    plan.name() + " · " + codes, r.at(), end, Priority.HIGH, r.membershipId(), end));
            acceptance.attachSaleWeigh(farm, task.id());
            targets.name(farm, task.id(), cows.stream().map(Item::cattleId).toList());
            repo.link(farm, planId, task.id());
            return repo.of(farm, planId).orElseThrow();
        });
    }
}
