package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.farm.spi.WorkerLotHandover;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceRepository.PlanLink;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.acceptance.WorkerPointsService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.Handover;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.HandoverItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.KeepersRequest;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Bàn giao lô (spec docs/superpowers/specs/2026-11-29-ban-giao-lo-design.md): new keepers for a lot are one handover,
 * done whole in one transaction or not at all. The lot's work from the day on is sorted task by task: not started and
 * not late goes to the new keepers (the primary, or the other when the primary is busy then); started, handed in or
 * returned work stays with who has it; late work stays unless the owner moves it; work the owner gave someone else
 * stays; work no new keeper is free for is left for the owner. A preview answers the same without writing.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LotHandoverService implements WorkerLotHandover {
    static final String MOVED = "MOVED", SHARED = "SHARED", KEPT_STARTED = "KEPT_STARTED", KEPT_OVERDUE = "KEPT_OVERDUE",
            KEPT_ASSIGNED = "KEPT_ASSIGNED", LEFT_BUSY = "LEFT_BUSY";
    private final FarmCommandGuard guard;
    private final LotKeeperService keeperService;
    private final LotKeeperRepository keepers;
    private final LotHandoverRepository handovers;
    private final AcceptanceService acceptance;
    private final WorkTaskLifecycleService work;
    private final WorkTimeService times;
    private final WorkerPointsService points;
    private final PlanHandOutService handOut;
    private final OperationsClock clock;

    /** Owner: what the handover would do; nothing is written. */
    @Transactional(readOnly = true)
    public Handover preview(UUID farm, UUID lot, KeepersRequest r) {
        keeperService.check(farm, lot, r);
        stale(farm, lot, r);
        return sort(farm, lot, r, null).handover();
    }

    /** Owner: the handover, once per Idempotency-Key (a retry gets the same answer). */
    @Transactional
    public Handover apply(UUID farm, UUID lot, String key, KeepersRequest r) {
        String command = key == null || key.isBlank() ? UUID.randomUUID().toString() : key;
        return guard.execute(farm, true, "PUT", "/production-batches/" + lot + "/keepers", command, r, Handover.class,
                () -> run(farm, lot, r, "CHANGE"));
    }

    /** Offboarding (#39): whether the leaving worker keeps a running lot from today on. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean keepsLot(UUID farm, UUID member) {
        return !keepers.lotsKeptBy(farm, member, clock.now().toLocalDate()).isEmpty();
    }

    /** Offboarding (#39): each lot the leaving worker keeps passes to who takes their work, one handover a lot. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void handOver(UUID farm, UUID from, UUID to) {
        LocalDate today = clock.now().toLocalDate();
        for (UUID lot : keepers.lotsKeptBy(farm, from, today)) {
            var team = new ArrayList<UUID>();
            for (UUID m : keepers.on(farm, lot, today)) team.add(m.equals(from) ? to : m);
            if (team.isEmpty()) team.add(to);
            run(farm, lot, new KeepersRequest(team.stream().distinct().toList(), today), "OFFBOARD");
        }
    }

    private Handover run(UUID farm, UUID lot, KeepersRequest r, String reason) {
        UUID actor = guard.lock(farm, true);
        keeperService.check(farm, lot, r);
        stale(farm, lot, r);
        // Who kept each handed day before the change: only their work moves.
        LocalDate today = clock.now().toLocalDate();
        var before = new HashMap<LocalDate, List<UUID>>();
        for (LocalDate day : keepers.handedDays(farm, lot, r.fromDate())) before.put(day, keepers.on(farm, lot, day));
        List<UUID> from = keepers.on(farm, lot, r.fromDate());
        keeperService.set(farm, lot, r);
        UUID id = UUID.randomUUID();
        var sorted = sort(farm, lot, r, new Apply(id, actor, before));
        var result = sorted.handover();
        handovers.insert(new LotHandoverRepository.Head(id, farm, lot, from, r.membershipIds(), r.fromDate(), r.moveOverdue(),
                reason, actor), result.moved(), result.kept(), result.shared(), result.left());
        for (int i = 0; i < result.items().size(); i++) handovers.item(id, farm, result.items().get(i), sorted.versions().get(i));
        // The next week goes to the new keepers once this is in; a failure there leaves it to the owner's next day view.
        if (TransactionSynchronizationManager.isSynchronizationActive())
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    try { handOut.run(farm, lot, today, PlanHandOutService.AHEAD_DAYS); }
                    catch (RuntimeException e) { log.warn("Handing out the lot's next days after a handover failed", e); }
                }
            });
        return new Handover(id, result.moved(), result.kept(), result.shared(), result.left(), result.items(),
                keeperService.list(farm, lot));
    }

    /** #27: the keepers the owner saw are not the lot's keepers any more. */
    private void stale(UUID farm, UUID lot, KeepersRequest r) {
        if (r.basedOn() == null) return;
        var now = keepers.on(farm, lot, clock.now().toLocalDate());
        if (!new HashSet<>(r.basedOn()).equals(new HashSet<>(now)))
            throw new AppException(ErrorCode.KEEPERS_CHANGED, "The lot's keepers changed meanwhile");
    }

    /** Writing a handover: its id, who does it, and who kept each day before the change. */
    private record Apply(UUID id, UUID actor, Map<LocalDate, List<UUID>> before) { }

    /** The handover's items, and beside each the version its task was left at. */
    private record Sorted(Handover handover, List<Long> versions) { }

    private Sorted sort(UUID farm, UUID lot, KeepersRequest r, Apply apply) {
        LocalDateTime now = clock.now();
        List<UUID> team = r.membershipIds();
        var items = new ArrayList<HandoverItem>();
        var taken = new HashMap<UUID, List<Window>>();
        int moved = 0, kept = 0, shared = 0, left = 0;
        var versions = new ArrayList<Long>();
        for (LocalDate day : keepers.handedDays(farm, lot, r.fromDate())) {
            List<UUID> old = apply != null ? apply.before().getOrDefault(day, List.of()) : keepers.on(farm, lot, day);
            for (PlanLink l : acceptance.planLinks(farm, day)) {
                if (!lot.equals(l.batch()) || "COMPLETED".equals(l.status()) || "CANCELLED".equals(l.status())) continue;
                String outcome;
                UUID to = l.assignee();
                long version = l.version();
                if (team.contains(l.assignee())) {
                    var helpers = others(team, l.assignee());
                    if (new HashSet<>(helpers).equals(new HashSet<>(l.helpers()))) continue;
                    outcome = SHARED;
                    if (apply != null) acceptance.shareWith(farm, l.task(), helpers);
                } else if (!old.contains(l.assignee())) {
                    outcome = KEPT_ASSIGNED;
                } else if (!"PLANNED".equals(l.status()) || !"OPEN".equals(l.review())) {
                    outcome = KEPT_STARTED;
                } else if (l.scheduledAt() != null && l.scheduledAt().isBefore(now) && !r.moveOverdue()) {
                    outcome = KEPT_OVERDUE;
                } else {
                    UUID lead = lead(farm, l, team, taken);
                    if (lead == null) {
                        outcome = LEFT_BUSY;
                    } else {
                        outcome = MOVED;
                        to = lead;
                        taken.computeIfAbsent(lead, k -> new ArrayList<>()).add(new Window(l.startsAt(), l.endsAt()));
                        if (apply != null) {
                            // Late before the handover: judged while it is still the old keeper's (the plan ran from day one).
                            points.chargeIfLateAt(farm, l.task(), now);
                            version = work.handoverForLot(farm, l.task(), l.version(), l.assignee(), lead).version();
                            acceptance.shareWith(farm, l.task(), others(team, lead));
                        }
                    }
                }
                switch (outcome) {
                    case MOVED -> moved++;
                    case SHARED -> shared++;
                    case LEFT_BUSY -> left++;
                    default -> kept++;
                }
                items.add(new HandoverItem(l.task(), l.title(), l.scheduledAt(), l.assignee(), to, outcome));
                versions.add(version);
            }
        }
        return new Sorted(new Handover(null, moved, kept, shared, left, items, List.of()), versions);
    }

    /** The new keeper who takes the task: the primary when free then, else the other; null when neither is. */
    private UUID lead(UUID farm, PlanLink l, List<UUID> team, Map<UUID, List<Window>> taken) {
        if (l.startsAt() == null || l.endsAt() == null) return team.getFirst();
        Window window = new Window(l.startsAt(), l.endsAt());
        for (UUID who : team) {
            boolean overlaps = taken.getOrDefault(who, List.of()).stream()
                    .anyMatch(w -> w.startsAt().isBefore(window.endsAt()) && window.startsAt().isBefore(w.endsAt()));
            if (!overlaps && times.standaloneFree(farm, l.task(), who, window)) return who;
        }
        return null;
    }

    private static List<UUID> others(List<UUID> team, UUID lead) {
        var rest = new ArrayList<>(team);
        rest.remove(lead);
        return List.copyOf(rest);
    }
}
