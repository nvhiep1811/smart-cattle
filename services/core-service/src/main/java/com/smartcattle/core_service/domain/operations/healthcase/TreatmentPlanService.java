package com.smartcattle.core_service.domain.operations.healthcase;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Evidence;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Task;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDayRepository;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanRepository;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.HealthRequest;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.Severity;
import com.smartcattle.core_service.domain.operations.health.HealthDtos.TreatmentRequest;
import com.smartcattle.core_service.domain.operations.health.HealthService;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.AssignRequest;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseDetail;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.CaseSummary;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.PlanItem;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.PlanRequest;
import com.smartcattle.core_service.domain.operations.healthcase.HealthCaseDtos.WorkItem;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CreateRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A treatment protocol on a sick cow (design: luồng làm việc, mục 10, sơ đồ B). The owner applies a protocol to the
 * case: a copy is kept with doses worked out from the cow's last weighing, and the case is being treated. Each day the
 * plan's tasks are the case's work, handed out like a lot's plan items; a treatment or temperature task, once accepted,
 * goes into the case as a treatment record (drug, dose, withdrawal) or a temperature report.
 */
@Service
@RequiredArgsConstructor
public class TreatmentPlanService {
    private final FarmCommandGuard guard;
    private final TreatmentPlanRepository repo;
    private final PlanEnding ending;
    private final HealthCaseRepository cases;
    private final CarePlanRepository templates;
    private final CarePlanDayRepository days;
    private final WorkTaskLifecycleService work;
    private final AcceptanceService acceptance;
    private final HealthService health;
    private final OperationsClock clock;

    @Transactional
    public CaseDetail apply(UUID farm, UUID caseId, String key, PlanRequest r) {
        return guard.execute(farm, true, "POST", "/health-cases/" + caseId + "/plan", key, r, CaseDetail.class, () -> {
            UUID actor = guard.authorize(farm, true);
            var open = cases.lock(farm, caseId).orElseThrow(TreatmentPlanService::notFound);
            if (open.version() != r.expectedVersion()) throw new AppException(ErrorCode.CONFLICT, "The case changed; reload it");
            if (open.status().equals("CLOSED")) throw new AppException(ErrorCode.CONFLICT, "The case is closed");
            var t = templates.template(farm, r.templateId());
            if (!"CATTLE".equals(t.scope()) || t.protocol() == null)
                throw new AppException(ErrorCode.INVALID_INPUT, "Apply a treatment protocol, not a lot method");
            var summary = cases.summary(farm, caseId).orElseThrow();
            var weight = repo.lastWeight(farm, summary.cattleId()).orElse(null);
            List<Task> doses = t.tasks().stream().map(task -> dosed(task, weight)).toList();
            int assess = t.protocol().assessDay() == null ? t.lengthDays() : t.protocol().assessDay();

            ending.end(farm, caseId, key);
            repo.insert(farm, caseId, summary.cattleId(), t.id(), t.name(), t.protocol().disease(), t.protocol().contagious(),
                    r.startDate(), t.lengthDays(), assess, weight, doses, actor);
            if (t.protocol().contagious()) cases.mark(farm, caseId, true, false);
            cases.move(farm, caseId, "TREATING", summary.diagnosis() == null ? t.protocol().disease() : null);
            cases.event(farm, caseId, "TREAT", actor, clock.now(), "Áp phác đồ " + t.name() + " từ " + r.startDate());
            return new CaseDetail(cases.summary(farm, caseId).orElseThrow(), cases.log(farm, caseId));
        });
    }

    /** A dose per head stays; one by weight ("ml/10kg", "ml/100kg") is worked out for this cow, by half a unit. */
    private static Task dosed(Task t, BigDecimal weight) {
        if (t.quantity() == null || t.unit() == null || !t.unit().contains("/")) return t;
        String base = t.unit().substring(0, t.unit().indexOf('/')), per = t.unit().substring(t.unit().indexOf('/') + 1);
        BigDecimal kg = per.equals("10kg") ? BigDecimal.TEN : per.equals("100kg") ? BigDecimal.valueOf(100) : null;
        if (kg == null) return new Task(t.kind(), t.title(), t.time(), t.durationMinutes(), t.fromDay(), t.toDay(), t.quantity(), base,
                t.type(), t.reviewLevel(), t.evidence(), t.feedTypeId(), t.medicationId());
        if (weight == null) throw new AppException(ErrorCode.CONFLICT, "Weigh the cow first: this protocol doses by weight");
        BigDecimal dose = t.quantity().multiply(weight).multiply(BigDecimal.TWO).divide(kg, 0, RoundingMode.HALF_UP)
                .divide(BigDecimal.TWO, 1, RoundingMode.UNNECESSARY);
        return new Task(t.kind(), t.title(), t.time(), t.durationMinutes(), t.fromDay(), t.toDay(), dose, base, t.type(),
                t.reviewLevel(), t.evidence(), t.feedTypeId(), t.medicationId());
    }

    /** The case's work on a date, by time, with what was handed out. */
    @Transactional(readOnly = true)
    public List<PlanItem> day(UUID farm, UUID caseId, LocalDate date) {
        guard.authorize(farm, true);
        cases.summary(farm, caseId).orElseThrow(TreatmentPlanService::notFound);
        return items(farm, caseId, date);
    }

    private List<PlanItem> items(UUID farm, UUID caseId, LocalDate date) {
        var plan = repo.covering(farm, caseId, date);
        if (plan.isEmpty()) return List.of();
        var p = plan.get();
        int day = (int) ChronoUnit.DAYS.between(p.start(), date) + 1;
        var links = repo.links(farm, caseId, date);
        var out = new ArrayList<PlanItem>();
        for (Task t : p.tasks().stream().filter(t -> t.fromDay() <= day && day <= t.toDay())
                .sorted(Comparator.comparing(Task::time)).toList()) {
            String slot = t.time() + "|" + t.title();
            var link = links.stream().filter(l -> l.slot().equals(slot)).findFirst().orElse(null);
            out.add(new PlanItem(slot, day, p.lengthDays(), t.title(), typeOf(t), t.time(), t.durationMinutes(), t.quantity(), t.unit(),
                    t.medicationId() == null ? null : repo.medicationName(farm, t.medicationId()).orElse(null),
                    link == null ? null : link.task(), link == null ? null : link.member(), link == null ? null : link.assignee(),
                    link == null ? null : link.status()));
        }
        return out;
    }

    /**
     * Every treated cow's work on a date for the day's board, by time. An item not handed out is suggested like a lot's
     * task: to the least loaded person of the cow's barn free for its whole window, else to nobody.
     */
    @Transactional(readOnly = true)
    public List<WorkItem> work(UUID farm, LocalDate date) {
        guard.authorize(farm, true);
        record Row(CaseSummary c, PlanItem i) {}
        var rows = new ArrayList<Row>();
        for (UUID caseId : repo.treatedOn(farm, date)) {
            var c = cases.summary(farm, caseId).orElseThrow();
            for (PlanItem i : items(farm, caseId, date)) rows.add(new Row(c, i));
        }
        rows.sort(Comparator.comparing((Row r) -> r.i().time()).thenComparing(r -> r.c().cattleCode()));

        Map<UUID, Integer> load = new HashMap<>(days.minutes(farm, date));
        Map<UUID, List<CarePlanDayRepository.Window>> busy = new HashMap<>(days.busy(farm, date));
        var out = new ArrayList<WorkItem>();
        for (Row row : rows) {
            var c = row.c();
            var i = row.i();
            UUID suggested = i.assignedMembershipId();
            if (i.workTaskId() == null) {
                var at = date.atTime(i.time());
                var window = new CarePlanDayRepository.Window(at, at.plusMinutes(i.durationMinutes()));
                suggested = repo.barnOf(farm, c.cattleId()).map(b -> days.barnPeople(farm, List.of(b))).orElse(List.of()).stream()
                        .filter(m -> busy.getOrDefault(m, List.of()).stream().noneMatch(window::overlaps))
                        .min(Comparator.comparingInt((UUID m) -> load.getOrDefault(m, 0))).orElse(null);
                if (suggested != null) {
                    load.merge(suggested, i.durationMinutes(), Integer::sum);
                    busy.computeIfAbsent(suggested, k -> new ArrayList<>()).add(window);
                }
            }
            var type = TaskTaxonomy.type(i.type()).orElseThrow();
            var evidence = evidenceFor(i);
            out.add(new WorkItem(c.id(), c.cattleId(), c.cattleCode(), c.barnName(), c.isolated(), c.contagious(), c.severity(),
                    c.planName(), i.day(), i.lengthDays(), i.slot(), i.title(), i.type(), i.time(), i.durationMinutes(), i.quantity(),
                    i.unit(), i.medicationName(), type.reviewLevel(), evidence == null ? type.evidence() : evidence, suggested,
                    i.workTaskId(), i.assignedMembershipId(), i.status()));
        }
        return out;
    }

    /** Hands one of the day's items to a worker as a work task of the case (evidence by its type). */
    @Transactional
    public PlanItem assign(UUID farm, UUID caseId, String key, AssignRequest r) {
        return guard.execute(farm, true, "POST", "/health-cases/" + caseId + "/assign", key, r, PlanItem.class, () -> {
            var summary = cases.summary(farm, caseId).orElseThrow(TreatmentPlanService::notFound);
            if (summary.status().equals("CLOSED")) throw new AppException(ErrorCode.CONFLICT, "The case is closed");
            var item = items(farm, caseId, r.date()).stream().filter(i -> i.slot().equals(r.slot())).findFirst()
                    .orElseThrow(() -> new AppException(ErrorCode.RESOURCE_NOT_FOUND, "No such task on this day of the case's plan"));
            if (item.workTaskId() != null) throw new AppException(ErrorCode.CONFLICT, "This task is already handed out");
            LocalDateTime at = r.date().atTime(item.time()), end = at.plusMinutes(item.durationMinutes());
            String dose = item.quantity() == null ? "" : " · " + item.quantity().stripTrailingZeros().toPlainString() + " " + item.unit()
                    + (item.medicationName() == null ? "" : " " + item.medicationName());
            var plan = repo.covering(farm, caseId, r.date()).orElseThrow();
            var task = work.create(farm, "case-plan:" + key, new CreateRequest(item.title() + " · " + summary.cattleCode(),
                    plan.name() + " · ngày " + item.day() + "/" + item.lengthDays() + dose, at, end, Priority.HIGH, r.membershipId(), end));
            acceptance.attachCase(farm, task.id(), item.type(), null, evidenceFor(item), caseId, r.date(), r.slot());
            return items(farm, caseId, r.date()).stream().filter(i -> i.slot().equals(r.slot())).findFirst().orElseThrow();
        });
    }

    /** A shot of a protocol's drug: the ear tag and the dose given; a photo of the vial label if at hand. */
    private static List<Evidence> evidenceFor(PlanItem item) {
        if (!"treat".equals(item.type()) || item.medicationName() == null) return null;
        return List.of(new Evidence("tag", "Thẻ tai", false), new Evidence("num", "Liều đã tiêm (" + item.unit() + ")", false),
                new Evidence("cam", "Ảnh nhãn lọ thuốc", true));
    }

    /**
     * Accepted work handed out from a case's plan goes into the case: a shot of the plan's drug as a treatment record
     * (the dose given, else the planned one; its withdrawal keeps the cow from sale), a temperature as a report.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void accepted(UUID farm, UUID taskId, Spec spec, LocalDateTime at) {
        var origin = repo.origin(farm, taskId);
        if (origin.isEmpty()) return;
        var o = origin.get();
        var plan = repo.covering(farm, o.caseId(), o.date());
        Task t = plan.flatMap(p -> p.tasks().stream().filter(x -> (x.time() + "|" + x.title()).equals(o.slot())).findFirst()).orElse(null);
        if (t == null) return;
        if (spec.taskType().equals("treat") && t.medicationId() != null) {
            BigDecimal given = number(spec, "num");
            BigDecimal dose = given != null ? given : t.quantity();
            if (dose == null || dose.signum() <= 0) return;
            health.createTreatment(farm, "case-task:" + taskId, new TreatmentRequest(o.cattleId(), null, t.medicationId(),
                    plan.get().disease() == null ? t.title() : plan.get().disease(),
                    dose.stripTrailingZeros().toPlainString() + " " + t.unit() + " · " + plan.get().name(), at, null, null, dose, null));
        } else if (spec.taskType().equals("temp")) {
            BigDecimal temperature = number(spec, "temp");
            if (temperature == null) return;
            health.createHealth(farm, "case-task:" + taskId, new HealthRequest(o.cattleId(), at, "Đo nhiệt theo phác đồ " + plan.get().name(),
                    temperature, Severity.MILD, null, null, null, null));
        }
    }

    /** The first value turned in for an item of this kind (the first of a list). */
    private static BigDecimal number(Spec spec, String kind) {
        for (Submitted s : spec.submitted()) {
            if (s.index() >= spec.evidence().size() || !spec.evidence().get(s.index()).kind().equals(kind)) continue;
            Object v = s.value() instanceof List<?> l && !l.isEmpty() ? l.get(0) : s.value();
            if (v instanceof Number n) return new BigDecimal(n.toString());
        }
        return null;
    }

    private static String typeOf(Task t) {
        return t.type() != null ? t.type() : "treat";
    }

    private static AppException notFound() {
        return new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Resource not found in selected farm");
    }
}
