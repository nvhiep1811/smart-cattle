package com.smartcattle.core_service.domain.operations.intake;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.catalog.api.LotOpening;
import com.smartcattle.core_service.domain.cattle.api.CattleAdmissions;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.CreateCattleRequest;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.Sex;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.PlanRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanService;
import com.smartcattle.core_service.domain.operations.careplan.LotKeeperService;
import com.smartcattle.core_service.domain.operations.careplan.PlanHandOutService;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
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
 * Nhập bò, handed in and accepted. Handing in needs every cow recorded and scanned. Accepting brings the cows into the
 * herd: each into its barn (the order's, or isolation for one that was not well) and the barn's lot, a new lot when the
 * barn stood empty (with the order's care method and the people of the intake as its keepers), its weight as the intake
 * weight and its temperature and signs as its first health record, which opens a case for a cow that showed signs.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class IntakeAcceptance {
    private final IntakeOrderRepository repo;
    private final CattleAdmissions cattle;
    private final HealthService health;
    private final LotOpening lots;
    private final CarePlanService plans;
    private final LotKeeperService keepers;
    private final PlanHandOutService handOut;
    private final AcceptanceService acceptance;
    private final OperationsClock clock;
    private final LotDocumentRepository documents;

    public void requireComplete(UUID farm, UUID task) {
        int[] gaps = repo.gaps(farm, task);
        if (gaps[2] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[2] + " cows of the intake have no ear tag number yet");
        if (gaps[0] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[0] + " cows of the intake are not recorded yet");
        if (gaps[1] > 0) throw new AppException(ErrorCode.INVALID_INPUT, gaps[1] + " cows of the intake have no whole skin set: a photo of each side and two AI close-ups");
    }

    public void accepted(UUID farm, UUID task, UUID owner) {
        var head = repo.head(farm, task).orElse(null);
        if (head == null) return;
        var lines = repo.pending(farm, task).stream().filter(l -> l.cattleId() == null).toList();
        if (lines.isEmpty()) return;
        // The price is each cow's purchase in the lot's profit: never made up (an intake given before it was required).
        if (head.pricePerHead() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "The intake has no price per head; call it off and give it again with one");
        // The age the owner gave is each cow's estimated age: never made up either.
        if (head.ageMonths() == null)
            throw new AppException(ErrorCode.INVALID_INPUT, "The intake has no age; call it off and give it again with one");
        LocalDate day = lines.stream().map(IntakeOrderRepository.Pending::recordedAt).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).map(LocalDateTime::toLocalDate).orElseThrow();
        UUID lot = repo.runningLot(farm, head.barnId()).map(m -> (UUID) m.get("id")).orElseGet(() -> open(farm, task, head, day));
        // A small barn: the other barns its cows went into join the same lot (a barn holds one lot).
        for (UUID barn : repo.lineBarns(farm, head.id()))
            if (!barn.equals(head.barnId())) lots.addBarn(farm, lot, barn);
        // The purchase papers kept with the intake are the lot's (tủ hồ sơ).
        documents.toLot(farm, task, lot);
        Sex sex = head.sex() == null ? Sex.MALE : Sex.valueOf(head.sex());
        for (var line : lines) {
            UUID barn = line.barnId() == null ? head.barnId() : line.barnId();
            UUID cow = cattle.admit(farm, owner, new CreateCattleRequest(line.earTagCode(), head.breed(), sex, null,
                    head.ageMonths(),
                    head.source() == null ? "Nhập bò" : head.source(), day,
                    head.pricePerHead(), line.weightKg(),
                    line.healthy() ? "Khoẻ" : "Có triệu chứng", barn, lot, null));
            repo.admitted(farm, line.id(), cow);
            health.intakeReading(farm, line.recordedBy() == null ? owner : line.recordedBy(), cow, line.recordedAt(),
                    line.temperature(), line.healthy(), line.signs(), line.otherSigns());
        }
    }

    /**
     * The barn stood empty: its lot starts with the intake, named by its kind and day, on the order's care method when the
     * stock can feed the first day (else the owner puts it on later), kept by the people who received the cows.
     */
    private UUID open(UUID farm, UUID task, IntakeOrderRepository.Head head, LocalDate day) {
        UUID lot = lots.open(farm, IntakeOrderRepository.newLotName(head.breed(), day), day, head.barnId());
        if (head.careTemplateId() != null) {
            var plan = new PlanRequest(head.careTemplateId(), day);
            if (!plans.supplies(farm, lot, plan).blocked()) plans.apply(farm, lot, plan);
        }
        var ref = acceptance.taskRef(farm, task).orElseThrow();
        var people = new ArrayList<UUID>();
        people.add(ref.assignee());
        people.addAll(ref.helpers());
        LocalDate today = clock.now().toLocalDate();
        // One worker, one lot (#38): who already keeps another running lot is not given this one; with nobody left the
        // lot waits for the owner to name its keepers.
        var workers = keepers.free(farm, lot, people.stream().filter(Objects::nonNull).distinct()
                .filter(m -> repo.fieldWorkers(farm, List.of(m)) == 1).toList(), today);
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
