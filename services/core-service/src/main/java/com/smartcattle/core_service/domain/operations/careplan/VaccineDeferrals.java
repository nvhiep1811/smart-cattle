package com.smartcattle.core_service.domain.operations.careplan;

import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What a case closing does to the lot vaccine doses its cow missed (tiêm bù): due at once when it was not sick, a week
 * after it recovered (so the vaccine does not meet the treatment), dropped with a cow culled or dead.
 */
@Service
@RequiredArgsConstructor
public class VaccineDeferrals {
    /** Days from recovering to the catch-up dose. */
    static final int AFTER_RECOVERY_DAYS = 7;

    private final VaccineCatchUpRepository repo;

    /** Caller holds the farm lock: a case was closed with this outcome on that day. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void caseClosed(UUID farm, UUID caseId, String outcome, LocalDate on) {
        switch (outcome) {
            case "NOT_SICK" -> repo.due(farm, caseId, on);
            case "RECOVERED" -> repo.due(farm, caseId, on.plusDays(AFTER_RECOVERY_DAYS));
            default -> repo.drop(farm, caseId);
        }
    }
}
