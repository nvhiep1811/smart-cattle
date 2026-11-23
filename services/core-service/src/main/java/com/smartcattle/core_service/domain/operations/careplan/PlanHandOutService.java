package com.smartcattle.core_service.domain.operations.careplan;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceRepository.PlanLink;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.AssignRequest;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.DayItem;
import com.smartcattle.core_service.domain.operations.careplan.CarePlanDtos.HandOut;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A lot's care plan handed out ahead to its keepers (1 chuồng = 1 lô, 1–2 người phụ trách): each item one task for the
 * day's primary keeper, shared with the other (either does it, once). Runs on the owner's word: when the keepers are
 * named, when a plan is applied or changed, and when the owner opens the day's work (a week ahead each time). Items
 * already handed out, or called off by the owner, are left alone; one nobody of the lot is free for stays for the owner.
 * Not transactional: each item is its own command, so one busy keeper does not undo the rest.
 */
@Service
@RequiredArgsConstructor
public class PlanHandOutService {
    /** How far ahead a lot's plan is handed out. */
    public static final int AHEAD_DAYS = 7;
    /** Why handed-out work of a lot's plan is called off. */
    static final String CHANGED = "Lịch lô đã đổi", REMOVED = "Lịch lô đã bỏ";
    /** Why a lot's handed-out work goes when cows left it: the last one, or some of them. */
    static final String EMPTIED = "Lô đã hết bò", SHRANK = "Lô đã bớt bò";
    private static final Set<ErrorCode> BUSY = Set.of(ErrorCode.WORK_TASK_TIME_CONFLICT, ErrorCode.WORK_TASK_TIME_UNVERIFIED);
    private final FarmCommandGuard guard;
    private final CarePlanDayService days;
    private final LotKeeperRepository keepers;
    private final AcceptanceService acceptance;
    private final WorkTaskLifecycleService work;
    private final OperationsClock clock;
    private final PlatformTransactionManager transactions;

    /** Owner only. One lot (batch) or every lot (null), for the days from `from`; days gone by are skipped. */
    public HandOut run(UUID farm, UUID batch, LocalDate from, int count) {
        guard.authorize(farm, true);
        var now = clock.now();
        int handed = 0, left = 0;
        for (LocalDate date = from; date.isBefore(from.plusDays(count)); date = date.plusDays(1)) {
            if (date.isBefore(now.toLocalDate())) continue;
            Set<String> given = new HashSet<>();
            for (PlanLink l : links(farm, date)) given.add(l.batch() + "|" + l.slot());
            for (DayItem item : days.day(farm, date).items()) {
                if (batch != null && !batch.equals(item.productionBatchId())) continue;
                if (given.contains(item.productionBatchId() + "|" + item.slot())) continue;
                if (!date.atTime(item.time()).isAfter(now)) continue;
                var team = keepers.on(farm, item.productionBatchId(), date);
                if (team.isEmpty()) continue;
                if (give(farm, item, date, team)) handed++;
                else left++;
            }
        }
        return new HandOut(handed, 0, left);
    }

    /**
     * New keepers from a date: the lot's handed-out work from then on, not started yet, goes to the keepers of its day
     * (the primary, shared with the other). Work nobody of them is free for stays where it was, for the owner.
     */
    public HandOut move(UUID farm, UUID batch, LocalDate from) {
        guard.authorize(farm, true);
        int moved = 0, left = 0;
        for (LocalDate date : keepers.handedDays(farm, batch, from)) {
            var team = keepers.on(farm, batch, date);
            if (team.isEmpty()) continue;
            for (PlanLink l : links(farm, date)) {
                if (!batch.equals(l.batch()) || !"PLANNED".equals(l.status()) || !"OPEN".equals(l.review())) continue;
                if (team.contains(l.assignee())) {
                    var helpers = others(team, l.assignee());
                    if (!helpers.equals(l.helpers())) {
                        own(() -> { share(farm, l.task(), helpers); return null; });
                        moved++;
                    }
                    continue;
                }
                if (reassign(farm, l, team)) moved++;
                else left++;
            }
        }
        return new HandOut(0, moved, left);
    }

    /**
     * After the lot's plan changed: its handed-out work not started yet that the plan no longer holds as it was is called
     * off, saying why, and its item given back; then the next week is handed out again. changed(date, slot) names the
     * items the change touched; an item the plan no longer has on that day goes in any case.
     */
    public HandOut redo(UUID farm, UUID batch, BiPredicate<LocalDate, String> changed) {
        return redo(farm, batch, changed, CHANGED);
    }

    /** As {@link #redo(UUID, UUID, BiPredicate)}, saying why (the lot's cows changed rather than its plan). */
    public HandOut redo(UUID farm, UUID batch, BiPredicate<LocalDate, String> changed, String why) {
        guard.authorize(farm, true);
        LocalDate today = clock.now().toLocalDate();
        var held = new java.util.HashMap<LocalDate, Set<String>>();
        int off = callOff(farm, batch, today, why, (date, slot) -> changed.test(date, slot)
                || !held.computeIfAbsent(date, d -> slots(farm, batch, d)).contains(slot));
        var again = run(farm, batch, today, AHEAD_DAYS);
        return new HandOut(again.handedOut(), off, again.leftForOwner());
    }

    /** The lot's plan taken off: its handed-out work not started yet goes with it (none is left without a plan). */
    public void dropAll(UUID farm, UUID batch) {
        dropAll(farm, batch, REMOVED);
    }

    /** As {@link #dropAll(UUID, UUID)}, saying why (the lot's last cow left). */
    public void dropAll(UUID farm, UUID batch, String why) {
        guard.authorize(farm, true);
        callOff(farm, batch, clock.now().toLocalDate(), why, (date, slot) -> true);
    }

    private int callOff(UUID farm, UUID batch, LocalDate from, String why, BiPredicate<LocalDate, String> goes) {
        int off = 0;
        for (LocalDate date : keepers.handedDays(farm, batch, from))
            for (PlanLink l : links(farm, date)) {
                if (!batch.equals(l.batch()) || !"PLANNED".equals(l.status()) || !"OPEN".equals(l.review()) || !goes.test(date, l.slot()))
                    continue;
                own(() -> {
                    work.cancel(farm, l.task(), key("off", batch, date, l.slot() + l.task(), null), new CancelRequest(l.version(), why));
                    acceptance.callOffPlanItem(farm, l.task());
                    return null;
                });
                off++;
            }
        return off;
    }

    /** The slots the lot's plan holds on a date. */
    private Set<String> slots(UUID farm, UUID batch, LocalDate date) {
        Set<String> out = new HashSet<>();
        for (DayItem item : days.day(farm, date).items()) if (batch.equals(item.productionBatchId())) out.add(item.slot());
        return out;
    }

    private boolean give(UUID farm, DayItem item, LocalDate date, List<UUID> team) {
        // The primary leads; when busy at that time the other keeper leads, still sharing it.
        for (UUID lead : team) {
            try {
                own(() -> days.assign(farm, key("give", item.productionBatchId(), date, item.slot(), lead),
                        new AssignRequest(item.productionBatchId(), date, item.slot(), lead), others(team, lead)));
                return true;
            } catch (RuntimeException e) {
                if (!busy(e)) throw e;
            }
        }
        return false;
    }

    private boolean reassign(UUID farm, PlanLink l, List<UUID> team) {
        for (UUID lead : team) {
            try {
                own(() -> {
                    work.patch(farm, l.task(), key("move", l.batch(), null, l.slot() + l.task(), lead),
                            new PatchRequest(l.version(), null, null, false, null, null, null, lead));
                    share(farm, l.task(), others(team, lead));
                    return null;
                });
                return true;
            } catch (RuntimeException e) {
                if (!busy(e)) throw e;
            }
        }
        return false;
    }

    /**
     * One item's work in its own transaction: a keeper busy at its time undoes that item whole (no task left without its
     * spec) and leaves the others. Callers run after a commit too (a new lot's plan once its intake is accepted), where
     * only a new transaction commits anything.
     */
    private <T> T own(Supplier<T> work) {
        var tx = new TransactionTemplate(transactions);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(s -> work.get());
    }

    private List<PlanLink> links(UUID farm, LocalDate date) {
        return new TransactionTemplate(transactions).execute(s -> acceptance.planLinks(farm, date));
    }

    private void share(UUID farm, UUID task, List<UUID> helpers) {
        new TransactionTemplate(transactions).executeWithoutResult(s -> acceptance.shareWith(farm, task, helpers));
    }

    /** The person already has work then (or their time cannot be checked): the other keeper is tried. */
    private static boolean busy(RuntimeException e) {
        if (e instanceof WorkTimeConflictException) return true;
        if (e instanceof AppException a && BUSY.contains(a.getErrorCode())) return true;
        for (Throwable c = e.getCause(); c != null; c = c.getCause())
            if (c instanceof org.postgresql.util.PSQLException sql && "23P01".equals(sql.getSQLState())) return true;
        return false;
    }

    private static List<UUID> others(List<UUID> team, UUID lead) {
        var rest = new ArrayList<>(team);
        rest.remove(lead);
        return List.copyOf(rest);
    }

    /** The same item to the same person is the same command (a retry replays it). */
    private static String key(String what, UUID batch, LocalDate date, String slot, UUID who) {
        return "auto-" + UUID.nameUUIDFromBytes((what + "|" + batch + "|" + date + "|" + slot + "|" + who).getBytes(StandardCharsets.UTF_8));
    }
}
