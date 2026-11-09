package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.cattle.api.CattleIsolation;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.careplan.VaccineDeferrals;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseSummary;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.DecisionRequest;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.Similar;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.SimilarCases;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sổ bệnh (design: luồng làm việc, mục 10). A cow has at most one open case; its reports and treatments attach to it.
 * A report on a healthy cow opens a case as SUSPECTED, with a time the owner should decide by (severe 30 minutes,
 * moderate 2 hours, mild the same day); a report within 30 days of a recovery reopens that case as a relapse. A
 * treatment moves the case to TREATING and keeps the cow from sale until the drug's withdrawal ends. Only the owner
 * decides: watch, treat, not sick, recovered, culled.
 */
@Service
@RequiredArgsConstructor
public class HealthCaseService {
    static final int CLOSED_SHOWN = 100;
    static final int RELAPSE_DAYS = 30;
    /** How far back the book is searched for alike cases, and how many are suggested. */
    static final int COMPARED = 2000, SUGGESTED = 3;

    /** What each action may follow, and where it leads. */
    private static final Map<String, Set<String>> FROM = Map.of(
            "WATCH", Set.of("SUSPECTED", "TREATING"),
            "TREAT", Set.of("SUSPECTED", "MONITORING", "REVIEW"),
            "NOT_SICK", Set.of("SUSPECTED", "MONITORING"),
            "RECOVERED", Set.of("MONITORING", "TREATING", "REVIEW"),
            "CULL", Set.of("SUSPECTED", "MONITORING", "TREATING", "REVIEW"));
    private static final Set<String> NEEDS_REASON = Set.of("NOT_SICK", "CULL");
    /** The actions that close the case, and with it end its plan. */
    private static final Set<String> CLOSING = Set.of("RECOVERED", "NOT_SICK", "CULL");

    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final HealthCaseRepository repo;
    private final OperationsClock clock;
    private final CattleIsolation isolation;
    private final PlanEnding plans;
    private final VaccineDeferrals catchUps;

    @Transactional(readOnly = true)
    public List<CaseSummary> list(UUID farm, String view) {
        guard.authorize(farm, true);
        return "CLOSED".equals(view) ? repo.closed(farm, CLOSED_SHOWN) : repo.open(farm);
    }

    /** Every member: what the field app shows on each cow that has a case (or is still kept from sale). */
    @Transactional(readOnly = true)
    public List<HealthCaseDtos.CowState> states(UUID farm) {
        guard.authorize(farm, false);
        return repo.states(farm, clock.now().toLocalDate());
    }

    @Transactional(readOnly = true)
    public CaseDetail detail(UUID farm, UUID id) {
        guard.authorize(farm, true);
        CaseSummary summary = repo.summary(farm, id).orElseThrow(HealthCaseService::notFound);
        return new CaseDetail(summary, repo.log(farm, id));
    }

    /** Older cases that looked like this one (another cow, or this cow before), best first. */
    @Transactional(readOnly = true)
    public SimilarCases similar(UUID farm, UUID id) {
        guard.authorize(farm, true);
        repo.summary(farm, id).orElseThrow(HealthCaseService::notFound);
        var all = repo.compared(farm, COMPARED);
        var now = all.stream().filter(c -> c.features().id().equals(id)).findFirst().orElse(null);
        if (now == null) return new SimilarCases(List.of(), null, 0);
        List<Similar> best = all.stream()
                // A cow found not sick is no sickness to learn from.
                .filter(c -> !c.features().id().equals(id) && c.features().openedAt().isBefore(now.features().openedAt())
                        && !"NOT_SICK".equals(c.outcome()))
                .flatMap(c -> CaseSimilarity.match(now.features(), c.features()).stream()
                        .map(m -> new Similar(c.features().id(), c.cattleId(), c.cattleCode(), c.status(), c.outcome(), c.diagnosis(),
                                c.features().openedAt(), m.percent(), m.reasons())))
                .sorted(java.util.Comparator.comparingInt(Similar::percent).reversed().thenComparing(Similar::openedAt,
                        java.util.Comparator.reverseOrder()))
                .limit(SUGGESTED).toList();
        var common = best.stream().filter(s -> s.diagnosis() != null)
                .collect(java.util.stream.Collectors.groupingBy(Similar::diagnosis, java.util.stream.Collectors.counting()))
                .entrySet().stream().max(Map.Entry.comparingByValue());
        return new SimilarCases(best, common.map(Map.Entry::getKey).orElse(null), common.map(e -> e.getValue().intValue()).orElse(0));
    }

    @Transactional
    public CaseDetail decide(UUID farm, UUID id, String key, DecisionRequest r) {
        return guard.execute(farm, true, "POST", "/health-cases/" + id + "/decision", key, r, CaseDetail.class, () -> {
            UUID actor = guard.authorize(farm, true);
            var open = repo.lock(farm, id).orElseThrow(HealthCaseService::notFound);
            if (open.version() != r.expectedVersion()) throw new AppException(ErrorCode.CONFLICT, "The case changed; reload it");
            if (!FROM.get(r.action()).contains(open.status()))
                throw new AppException(ErrorCode.CONFLICT, "This case cannot be " + r.action().toLowerCase() + " now");
            String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
            String diagnosis = r.diagnosis() == null || r.diagnosis().isBlank() ? null : r.diagnosis().strip();
            if (NEEDS_REASON.contains(r.action()) && note == null) throw new AppException(ErrorCode.INVALID_INPUT, "A reason is required");

            LocalDateTime at = clock.now();
            if (CLOSING.contains(r.action())) plans.end(farm, id, key);
            switch (r.action()) {
                case "WATCH" -> repo.move(farm, id, "MONITORING", diagnosis);
                case "TREAT" -> repo.move(farm, id, "TREATING", diagnosis);
                case "RECOVERED" -> repo.close(farm, id, "RECOVERED", note, diagnosis, actor, at);
                case "NOT_SICK" -> repo.close(farm, id, "NOT_SICK", note, diagnosis, actor, at);
                default -> repo.close(farm, id, "CULLED", note, diagnosis, actor, at);
            }
            // The lot's vaccine doses it missed while handled fall due, or are dropped with the cow.
            if (CLOSING.contains(r.action()))
                catchUps.caseClosed(farm, id, r.action().equals("CULL") ? "CULLED" : r.action(), at.toLocalDate());
            repo.event(farm, id, r.action().equals("CULL") ? "CULLED" : r.action(), actor, at,
                    diagnosis == null ? note : note == null ? "Chẩn đoán: " + diagnosis : note + " · Chẩn đoán: " + diagnosis);
            return new CaseDetail(repo.summary(farm, id).orElseThrow(), repo.log(farm, id));
        });
    }

    /** A temperature check: it joins the cow's open case as a follow-up reading; it opens or reopens none. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void measured(UUID farm, UUID cattle, UUID record) {
        repo.openOf(farm, cattle).ifPresent(open -> repo.attachHealthRecord(farm, record, open.id()));
    }

    /**
     * A health record was written for a cow: it joins the cow's open case, reopens a recent one, or opens a case. With
     * picked signs the record keeps their triage, and a contagious sign marks the case. A report that pulls the cow out
     * may come with its separation, done at once: MOVED into an isolation barn (the cow keeps its lot) or IN_PLACE.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID observed(UUID farm, UUID cattle, UUID record, String severity, LocalDateTime at, UUID actor,
            HealthSigns.Triage triage, List<String> signs, String separation, UUID isolationBarn) {
        var open = repo.openOf(farm, cattle);
        UUID caseId;
        if (open.isPresent()) {
            caseId = open.get().id();
            if (rank(severity) > rank(open.get().severity())) repo.worse(farm, caseId, severity);
        } else {
            var relapse = repo.recoveredSince(farm, cattle, at.minusDays(RELAPSE_DAYS));
            if (relapse.isPresent()) {
                caseId = relapse.get();
                repo.reopen(farm, caseId, severity, decideBy(severity, at));
                repo.event(farm, caseId, "REOPENED", actor, at, "Tái phát trong " + RELAPSE_DAYS + " ngày sau khi khỏi");
            } else {
                caseId = repo.insert(farm, cattle, "SUSPECTED", severity, source(), actor, at, decideBy(severity, at));
                repo.event(farm, caseId, "OPENED", actor, at, null);
            }
        }
        repo.attachHealthRecord(farm, record, caseId);
        if (triage != null) {
            repo.triaged(farm, record, signs, triage.level(), separation);
            repo.mark(farm, caseId, triage.contagious(), "IN_PLACE".equals(separation));
        }
        if ("MOVED".equals(separation)) {
            isolation.isolate(farm, cattle, isolationBarn, actor, at, "Tách ngay: " + HealthSigns.labels(signs));
            repo.event(farm, caseId, "SEPARATED", actor, at, "Tách sang chuồng cách ly");
        } else if ("IN_PLACE".equals(separation)) {
            repo.event(farm, caseId, "SEPARATED", actor, at, "Tách tại chỗ, chờ chuyển sang chuồng cách ly");
        }
        return caseId;
    }

    /**
     * A treatment was given: it joins the cow's open case (opening one if there is none) and the case is being treated;
     * a drug with a withdrawal period keeps the cow from sale until it ends.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID treated(UUID farm, UUID cattle, UUID record, LocalDateTime startedAt, LocalDateTime endedAt,
            Integer withdrawalDays, UUID actor) {
        var open = repo.openOf(farm, cattle);
        UUID caseId;
        if (open.isPresent()) {
            caseId = open.get().id();
            if (!open.get().status().equals("TREATING")) {
                repo.move(farm, caseId, "TREATING", null);
                repo.event(farm, caseId, "TREAT", actor, startedAt, null);
            }
        } else {
            caseId = repo.insert(farm, cattle, "TREATING", null, source(), actor, startedAt, null);
            repo.event(farm, caseId, "OPENED", actor, startedAt, null);
        }
        repo.attachTreatment(farm, record, caseId);
        if (withdrawalDays != null && withdrawalDays > 0)
            repo.withdrawalUntil(farm, caseId, (endedAt == null ? startedAt : endedAt).toLocalDate().plusDays(withdrawalDays));
        return caseId;
    }

    private String source() {
        return tenant.getRole() == FarmRole.FARM_OWNER ? "OWNER" : "WORKER";
    }

    /** When the owner should have decided on a new report: severe 30 minutes, moderate 2 hours, mild the same day. */
    static LocalDateTime decideBy(String severity, LocalDateTime at) {
        return switch (severity == null ? "MILD" : severity) {
            case "SEVERE" -> at.plusMinutes(30);
            case "MODERATE" -> at.plusHours(2);
            default -> at.toLocalDate().atTime(LocalTime.of(23, 59));
        };
    }

    private static int rank(String severity) {
        return severity == null ? 0 : switch (severity) {
            case "SEVERE" -> 3;
            case "MODERATE" -> 2;
            default -> 1;
        };
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
