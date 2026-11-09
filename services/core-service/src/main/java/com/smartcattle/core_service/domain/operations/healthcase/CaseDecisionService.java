package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.DecisionRequest;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * The owner's decision on a case, then what follows it. A cow closed well while in isolation is walked back by a task
 * handed out in its own transaction, so a task that cannot be given (the person has no time then) never undoes the
 * decision: the case then waits for the owner to hand it out by hand.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CaseDecisionService {
    private static final Set<String> BACK = Set.of("RECOVERED", "NOT_SICK");

    private final HealthCaseService cases;
    private final CaseReturnService returns;

    public CaseDetail decide(UUID farm, UUID id, String key, DecisionRequest r) {
        CaseDetail decided = cases.decide(farm, id, key, r);
        var c = decided.summary();
        if (!BACK.contains(r.action()) || !c.isolated() || c.returnTaskId() != null) return decided;
        try {
            returns.handOutAfterClosing(farm, id, key);
        } catch (AppException e) {
            log.warn("Walking cow {} of case {} back was not handed out: {}", c.cattleCode(), id, e.getMessage());
            return decided;
        }
        return cases.detail(farm, id);
    }
}
