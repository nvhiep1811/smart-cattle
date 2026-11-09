package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A case's plan ends when a new round is applied or the case is closed. Its work not yet started is cancelled, so no
 * one gives a recovered cow the old drug. Work under way (started, or handed in and waiting for review) must be done
 * first: a shot given has to reach the case's record and its withdrawal.
 */
@Component
@RequiredArgsConstructor
class PlanEnding {
    private final TreatmentPlanRepository repo;
    private final WorkTaskLifecycleService work;

    @Transactional(propagation = Propagation.MANDATORY)
    void end(UUID farm, UUID caseId, String key) {
        var open = repo.unfinished(farm, caseId);
        if (open.stream().anyMatch(t -> t.status().equals("IN_PROGRESS")))
            throw new AppException(ErrorCode.CONFLICT, "Work of the case's plan is under way; finish or cancel it first");
        for (var t : open)
            work.cancel(farm, t.id(), "case-end:" + key + ":" + t.id(), new CancelRequest(t.version(), "Phác đồ của ca đã kết thúc"));
        repo.end(farm, caseId);
    }
}
