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
 * Phiếu xuất bán: the owner hands a ticket's Cân & giao bò to one worker (by default the lot's keeper, at the buyer's
 * time), who goes cow by cow on the field app: each cow's full readings, then on the truck, held back or not found. The
 * owner then confirms the delivery on the ticket (SaleDeliveryService). One run at a time per ticket; a cancelled one can
 * be handed out again.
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
    private final com.smartcattle.core_service.domain.operations.careplan.LotKeeperRepository keepers;
    private final com.smartcattle.core_service.domain.sales.policy.SaleWithdrawalPolicy withdrawal;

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
            // A cow given a drug since the ticket was made may still be in withdrawal at the run's time: not loaded.
            var at = r.at() != null ? r.at() : plan.pickupAt();
            if (at == null) throw new AppException(ErrorCode.INVALID_INPUT, "Say when the weighing starts or when the buyer comes");
            UUID who = r.membershipId() != null ? r.membershipId() : plan.productionBatchId() == null ? null
                    : keepers.on(farm, plan.productionBatchId(), at.toLocalDate()).stream().findFirst().orElse(null);
            if (who == null) throw new AppException(ErrorCode.INVALID_INPUT, "Name who weighs: the lot has no keeper that day");
            var times = new java.util.LinkedHashMap<UUID, java.time.LocalDateTime>();
            cows.forEach(c -> times.put(c.cattleId(), at));
            var clear = withdrawal.clearances(farm, times);
            var blocked = cows.stream().filter(c -> !clear.get(c.cattleId()).safe()).map(Item::cattleCode).toList();
            if (!blocked.isEmpty())
                throw new AppException(ErrorCode.CONFLICT, "Cattle still in withdrawal at the run's time: " + String.join(", ", blocked));
            var end = at.plusMinutes(Math.max(15, (long) MINUTES_A_COW * cows.size()));
            // The cows are the work's own list (its targets), not repeated in its text.
            // Where the cows stand first: the field app shows it as the work's place.
            String where = repo.barnsOf(farm, cows.stream().map(Item::cattleId).toList());
            var task = work.create(farm, "sale-weigh:" + key, new CreateRequest("Cân & giao bò · " + cows.size() + " con",
                    (where.isEmpty() ? "" : where + " · ") + plan.name(), at, end, Priority.HIGH, who, end));
            acceptance.attachSaleWeigh(farm, task.id());
            targets.name(farm, task.id(), cows.stream().map(Item::cattleId).toList());
            repo.link(farm, planId, task.id());
            return repo.of(farm, planId).orElseThrow();
        });
    }
}
