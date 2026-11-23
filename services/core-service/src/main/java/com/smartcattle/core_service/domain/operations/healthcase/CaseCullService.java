package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CullRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.spi.CullExitEffects;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A case closed as culled (Tiêu huỷ) is carried out by work the owner hands out: strict review, the vet's record and
 * photos as evidence. Until the owner accepts it the cow stays on the farm, waiting; once accepted it leaves the farm
 * (an exit record, no longer counted in its barn or lot) at the time the work was handed in. Returned work changes
 * nothing.
 */
@Service
@RequiredArgsConstructor
public class CaseCullService {
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("HH:mm dd/MM");
    /** How long culling one cow is planned to take. */
    static final int MINUTES = 60;

    private final FarmCommandGuard guard;
    private final HealthCaseRepository cases;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final CullExitEffects exits;
    private final OperationsClock clock;

    @Transactional
    public CaseDetail give(UUID farm, UUID caseId, String key, CullRequest r) {
        return guard.execute(farm, true, "POST", "/health-cases/" + caseId + "/cull", key, r, CaseDetail.class, () -> {
            UUID actor = guard.authorize(farm, true);
            var c = cases.summary(farm, caseId).orElseThrow(CaseCullService::notFound);
            if (!"CLOSED".equals(c.status()) || !"CULLED".equals(c.outcome()))
                throw new AppException(ErrorCode.CONFLICT, "Only a case closed as culled is carried out");
            if (c.exited()) throw new AppException(ErrorCode.CONFLICT, "The cow has left the farm");
            if (c.cullTaskId() != null && !"COMPLETED".equals(c.cullStatus()))
                throw new AppException(ErrorCode.CONFLICT, "Culling is already handed out");

            LocalDateTime end = r.at().plusMinutes(MINUTES);
            String why = "Tiêu huỷ theo sổ bệnh" + (c.closeNote() == null ? "" : " · " + c.closeNote())
                    + (c.barnName() == null ? "" : " · đang ở " + c.barnName());
            var task = work.create(farm, "case-cull:" + key, new CreateRequest("Tiêu huỷ " + c.cattleCode(), why, r.at(), end,
                    Priority.HIGH, r.membershipId(), end));
            acceptance.attachCull(farm, task.id(), caseId);
            cases.event(farm, caseId, "CULL", actor, clock.now(), "Giao tiêu huỷ lúc " + r.at().format(WHEN));
            return cases.detail(farm, caseId).orElseThrow();
        });
    }

    /** The culling is accepted: the cow leaves the farm at the time the work was handed in. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean accepted(UUID farm, UUID task, LocalDateTime at, UUID owner) {
        var cull = cases.cullOf(farm, task);
        if (cull.isEmpty()) return false;
        var c = cull.get();
        if (!"CULLED".equals(c.outcome())) return true;
        exits.exitByWork(farm, c.cattleId(), "CULL", at, c.closeNote() == null ? "Tiêu huỷ" : c.closeNote(), owner);
        cases.event(farm, c.caseId(), "EXITED", owner, at, "Đã tiêu huỷ, rời trại");
        return true;
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
