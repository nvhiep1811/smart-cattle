package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.domain.cattle.api.CattleMovementCheck;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.cattle.api.CattleIsolation;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.ReturnRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskTitles;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A cow that recovered, or was not sick (or whose case was closed before the book), while in an isolation barn goes back by a work task (design: luồng làm việc,
 * mục 10). The owner hands out "Đưa … về …": into its lot's barn or a vacant barn that the lot can take. The cow moves only when the worker who walks it back hands the task in, so the record says
 * where it really stands; a cow sick again before that stays where it is.
 */
@Service
@RequiredArgsConstructor
public class CaseReturnService {
    private static final Set<String> BACK = Set.of("RECOVERED", "NOT_SICK");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm dd/MM");
    /** How long walking one cow back is planned to take. */
    static final int MINUTES = 15;

    private final FarmCommandGuard guard;
    private final HealthCaseRepository cases;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final CattleIsolation isolation;
    private final CattleMovementCheck movementCheck;
    private final OperationsClock clock;

    @Transactional
    public CaseDetail give(UUID farm, UUID caseId, String key, ReturnRequest r) {
        return guard.execute(farm, true, "POST", "/health-cases/" + caseId + "/return", key, r, CaseDetail.class, () -> {
            UUID actor = guard.authorize(farm, true);
            var c = cases.summary(farm, caseId).orElseThrow(CaseReturnService::notFound);
            // A case closed before the book (no outcome) left its cow in isolation the same way.
            if (!"CLOSED".equals(c.status()) || c.outcome() != null && !BACK.contains(c.outcome()))
                throw new AppException(ErrorCode.CONFLICT, "Only a cow that recovered or was not sick goes back");
            if (!c.isolated()) throw new AppException(ErrorCode.CONFLICT, "The cow is not in an isolation barn");
            if (c.returnTaskId() != null && !"COMPLETED".equals(c.returnStatus()))
                throw new AppException(ErrorCode.CONFLICT, "Walking it back is already handed out");
            var barn = cases.barn(farm, r.toBarnId()).orElseThrow(() -> new AppException(ErrorCode.INVALID_INPUT, "Unknown barn"));
            if (barn.isolation()) throw new AppException(ErrorCode.INVALID_INPUT, "Return to a barn that is not for isolation");
            movementCheck.validateMoveGroup(farm, List.of(c.cattleId()), r.toBarnId());

            LocalDateTime end = r.at().plusMinutes(MINUTES);
            String why = WorkTaskTitles.from(List.of(c.barnName()),
                    (c.outcome() == null ? "Ca đã đóng" : c.outcome().equals("RECOVERED") ? "Khỏi bệnh" : "Không bệnh")
                    + (c.diagnosis() == null ? "" : " · " + c.diagnosis()));
            var task = work.create(farm, "case-return:" + key, new CreateRequest(WorkTaskTitles.move(List.of(c.cattleCode()), barn.name()), why,
                    r.at(), end, Priority.NORMAL, r.membershipId(), end));
            acceptance.attachReturn(farm, task.id(), caseId, r.toBarnId());
            cases.event(farm, caseId, "RETURN", actor, clock.now(), "Giao đưa về " + barn.name() + " lúc " + r.at().format(WHEN));
            return cases.detail(farm, caseId).orElseThrow();
        });
    }

    /**
     * Right after the owner closes a case well (recovered, not sick) for a cow still in isolation, walking it back is
     * handed out at once: to its lot's barn (one lot, one barn), else the barn it was pulled from; to the worker who
     * pulled it out, else a worker of that barn; from the next five minutes. Without a barn or a person, or when that
     * time does not fit the person, nothing is given and the owner hands it out by hand.
     */
    @Transactional
    public void handOutAfterClosing(UUID farm, UUID caseId, String key) {
        var c = cases.summary(farm, caseId).orElseThrow(CaseReturnService::notFound);
        if (!"CLOSED".equals(c.status()) || !BACK.contains(c.outcome()) || !c.isolated() || c.returnTaskId() != null) return;
        var pulled = cases.pulled(farm, c.cattleId());
        UUID barn = c.homeBarnId() != null ? c.homeBarnId() : pulled.map(HealthCaseRepository.Pulled::fromBarnId).orElse(null);
        if (barn == null || cases.barn(farm, barn).filter(b -> !b.isolation() && b.active()).isEmpty()) return;
        // Who pulled it out walks it back; nobody recorded pulling it: its lot's keeper today.
        UUID who = pulled.map(HealthCaseRepository.Pulled::membershipId)
                .or(() -> cases.cowKeeper(farm, c.cattleId(), clock.now().toLocalDate())).orElse(null);
        if (who == null) return;
        LocalDateTime now = clock.now();
        LocalDateTime at = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(5 - now.getMinute() % 5);
        try {
            movementCheck.validateMoveGroup(farm, List.of(c.cattleId()), barn);
        } catch (AppException ex) {
            if (ex.getErrorCode() == ErrorCode.CONFLICT || ex.getErrorCode() == ErrorCode.BARN_HELD_BY_OTHER_LOT) return;
            throw ex;
        }
        give(farm, caseId, "back:" + key, new ReturnRequest(barn, at, who));
    }

    /** The walk back is handed in: the cow is moved, unless it fell sick again meanwhile (its case reopened). */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean accepted(UUID farm, UUID task, LocalDateTime at, UUID by) {
        var back = cases.returnOf(farm, task);
        if (back.isEmpty()) return false;
        if (!"CLOSED".equals(back.get().caseStatus())) return true;
        var b = back.get();
        isolation.release(farm, b.cattleId(), b.barnId(), by, at, "Khỏi bệnh, về " + b.barnName());
        cases.event(farm, b.caseId(), "RETURNED", by, at, "Về " + b.barnName());
        return true;
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
