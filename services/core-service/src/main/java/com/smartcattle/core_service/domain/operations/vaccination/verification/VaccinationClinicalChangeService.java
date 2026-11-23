package com.smartcattle.core_service.domain.operations.vaccination.verification;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.vaccination.verification.VerificationDtos.SessionStatus;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.valid;

/** Joins the owner clinical command after its current actual projection has been updated. */
@Service
@RequiredArgsConstructor
public class VaccinationClinicalChangeService {
    private final FarmCommandGuard guard;
    private final VaccinationSessionAccess access;
    private final ClinicalVaccinationRepository actuals;
    private final VaccinationExecutionRepository sessions;
    private final VaccinationDecisionRepository decisions;
    private final VaccinationAmendmentRepository amendments;
    private final VaccineReconciliationRepository materials;

    @Transactional(propagation = Propagation.MANDATORY)
    public void changed(UUID farm, UUID record, UUID actor, String reason, boolean voided) {
        UUID currentActor = guard.lock(farm, true);
        access.requireOwner(farm);
        // Neither an actor argument nor a tool/MCP authority replaces the live owner grant.
        if (!currentActor.equals(actor)) throw new AppException(ErrorCode.FORBIDDEN);
        valid(record != null && reason != null && !reason.isBlank() && reason.length() <= 2000
                && reason.indexOf('\0') < 0, "A record and bounded clinical reason are required");
        var actual = actuals.require(farm, record);
        available(actual.version() > 0 && (voided ? "VOIDED" : "ACTIVE").equals(actual.status()),
                "Clinical projection must be updated before verification");
        if (actual.sessionId() == null) return;

        var session = sessions.get(farm, actual.sessionId(), true);
        access.requireOwner(farm);
        Long previous = decisions.cohort(farm, session.id());
        if (voided) materials.allocations(farm, session, actor, record, List.of(), reason);
        if (previous != null) {
            // Freeze copies only active records. Changed active input gets a fresh required review;
            // unchanged inputs retain their lineage, while historical cohorts remain append-only.
            amendments.freeze(farm, session, actor, previous, Set.of(), Set.of(record), Set.of(), Set.of());
            decisions.resolution(farm, session, actor, "AMEND", reason);
        }
        decisions.advance(farm, session, actor, previous == null ? SessionStatus.OPEN : SessionStatus.DISPUTED,
                voided ? "CLINICAL_VOID" : "CLINICAL_CORRECTION", record, reason);
    }
}
