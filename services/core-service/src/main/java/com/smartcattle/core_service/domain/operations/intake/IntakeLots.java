package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.domain.catalog.api.LotOpening;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanService;
import com.smartcattle.core_service.domain.operations.careplan.LotKeeperService;
import com.smartcattle.core_service.domain.operations.careplan.PlanHandOutService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Opens a lot for an intake — shared between accepted worker intakes and owner self-entered intakes.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IntakeLots {
    private final IntakeOrderRepository repo;
    private final LotOpening lots;
    private final CarePlanService plans;
    private final LotKeeperService keepers;
    private final PlanHandOutService handOut;
    private final OperationsClock clock;

    /**
     * The barn stood empty: its lot starts with the intake, named by its kind and day, on the order's care method when the
     * stock can feed the first day (else the owner puts it on later), kept by up to two free field workers from {@code people}.
     */
    public UUID open(UUID farm, String breed, UUID careTemplateId, UUID barn, LocalDate day, List<UUID> people) {
        UUID lot = lots.open(farm, IntakeOrderRepository.newLotName(breed, day), day, barn);
        if (careTemplateId != null) {
            var plan = new PlanRequest(careTemplateId, day);
            if (!plans.supplies(farm, lot, plan).blocked()) plans.apply(farm, lot, plan);
        }
        LocalDate today = clock.now().toLocalDate();
        // One worker, one lot (#38): who already keeps another running lot is not given this one; with nobody left the
        // lot waits for the owner to name its keepers.
        List<UUID> candidates = people == null ? List.of() : people.stream().filter(Objects::nonNull).distinct()
                .filter(m -> repo.fieldWorkers(farm, List.of(m)) == 1).toList();
        var workers = candidates.isEmpty() ? List.<UUID>of() : keepers.free(farm, lot, candidates, today);
        if (!workers.isEmpty()) keepers.set(farm, lot, new KeepersRequest(workers.subList(0, Math.min(2, workers.size())), today));
        // The plan's next days go to the keepers once the cows are in (outside this transaction, like the owner's hand-out).
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try { handOut.run(farm, lot, today, PlanHandOutService.AHEAD_DAYS); }
                catch (RuntimeException e) { log.warn("Handing out a new lot's plan failed", e); }
            }
        });
        return lot;
    }
}
