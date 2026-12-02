package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.SelfReportRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Submitted;
import com.smartcattle.core_service.domain.operations.acceptance.TaskTaxonomy.Type;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Làm rồi gửi duyệt": a worker saw something to do, did it, and sends the proof. It becomes their own task, started
 * when the work began, holding the typed evidence; photos are bound and it is handed in through the usual endpoints,
 * and the owner reviews it like any other. Work that moves, sells, ends or medicates cattle, takes stock in or feeds a
 * lot's ration is the owner's to give, so it is asked for first and never reported as done.
 */
@Service
@RequiredArgsConstructor
public class SelfReportService {
    static final Set<String> TYPES = Set.of("water", "clean", "bath", "hoof", "exam", "sanit", "stockcount", "other");
    private static final Duration LOOK_BACK = Duration.ofHours(24);
    /** Tolerate minor device clock drift ahead of server time when the worker taps "Vừa xong". */
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final AcceptanceRepository repo;
    private final OperationsClock clock;
    private final TaskTargetService targets;

    @Transactional
    public Spec report(UUID farm, String key, SelfReportRequest r) {
        return guard.execute(farm, false, "POST", "/work-tasks/self-reports", key, r, Spec.class, () -> {
            UUID actor = guard.authorize(farm, false);
            if (!TYPES.contains(r.taskType()))
                throw new AppException(ErrorCode.INVALID_INPUT, "This work is asked for first, not reported as done");
            Type type = AcceptanceService.typeOf(r.taskType());
            var now = clock.now();
            if (r.doneAt().isAfter(now.plus(CLOCK_SKEW)) || r.doneAt().isBefore(now.minus(LOOK_BACK)))
                throw new AppException(ErrorCode.INVALID_INPUT, "doneAt must be within the last 24 hours");
            var effectiveDoneAt = r.doneAt().isAfter(now) ? now : r.doneAt();
            String title = r.title() == null || r.title().isBlank() ? type.name() : r.title().strip();
            String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();

            UUID task = UUID.randomUUID();
            repo.insertSelfReport(farm, task, actor, tenant.getMembershipId(), title, note,
                    effectiveDoneAt.minusMinutes(r.durationMinutes()), effectiveDoneAt);
            // The owner always looks at work nobody gave: an automatic type is reviewed at least lightly.
            String level = "auto".equals(type.reviewLevel()) ? "light" : type.reviewLevel();
            Spec spec = repo.put(farm, task, type.key(), level, type.evidence());
            List<Submitted> items = r.items() == null ? List.of() : r.items();
            if (!items.isEmpty()) {
                var next = new ArrayList<Submitted>();
                for (Submitted s : items) {
                    if (s.index() >= spec.evidence().size())
                        throw new AppException(ErrorCode.INVALID_INPUT, "No evidence item at this index");
                    AcceptanceService.check(spec.evidence().get(s.index()).kind(), s.value());
                    next.removeIf(o -> o.index().equals(s.index()));
                    next.add(s);
                }
                next.sort((a, b) -> a.index() - b.index());
                spec = repo.submit(farm, task, next, actor);
            }
            if (r.cattleIds() != null && !r.cattleIds().isEmpty()) targets.name(farm, task, r.cattleIds());
            repo.event(farm, task, "SELF_REPORT", actor, note, null);
            return spec;
        });
    }
}
