package com.smartcattle.core_service.domain.operations.acceptance;

import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.LateExcuseRequest;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.MemberPoints;
import com.smartcattle.core_service.domain.operations.acceptance.AcceptanceDtos.Spec;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The workers' points (design: khẩn cấp và điểm nhân viên, mục 5). Points are written by the owner's decisions and by
 * the late scan, never by a worker's own request, and only ever added: a correction is a line reversing an older one.
 * Reading them: an owner sees every worker of the month, a worker only their own.
 */
@Service
@RequiredArgsConstructor
public class WorkerPointsService {
    static final String READINGS_OK = "READINGS_OK", URGENT_CONFIRMED = "URGENT_CONFIRMED",
            RECHECK_CONFIRMED = "RECHECK_CONFIRMED", HELD_WRONG = "HELD_WRONG", HELD_REVERSED = "HELD_REVERSED",
            LATE_URGENT = "LATE_URGENT", LATE_NORMAL = "LATE_NORMAL", LATE_EXCUSED = "LATE_EXCUSED",
            OTHER_WORK_OK = "OTHER_WORK_OK";
    /** Maximum rewarded self-reported "Việc khác" approvals per worker per local day (anti-farming cap). */
    static final int OTHER_WORK_DAILY_CAP = 3;
    private static final Map<String, String> EXCUSES = Map.of("WEATHER", "Mưa bão", "CALVING", "Bò đẻ",
            "EMERGENCY", "Cấp cứu", "EARLIER_WORK", "Việc trước kéo dài", "BUYER_LATE", "Khách chưa tới",
            "OFFLINE_ON_TIME", "Làm đúng hạn, gửi muộn do mất sóng");
    /** Work done in time whose hand-in reached the server only later (no signal). */
    static final String OFFLINE_ON_TIME = "OFFLINE_ON_TIME";
    /** A sale run whose buyer did not come is excused on its own, with this reason. */
    static final String BUYER_LATE = "BUYER_LATE";
    private final FarmCommandGuard guard;
    private final TenantContext tenant;
    private final WorkerPointsRepository book;
    private final AcceptanceRepository specs;
    private final com.smartcattle.core_service.domain.notifications.api.WorkReviewNotifications notifications;

    /** A line for the work, at most once per kind; plain readings at most once per worker, cow and day. */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<UUID> add(UUID farm, UUID member, UUID task, UUID cattle, String kind, int points, String reason, LocalDate day) {
        return member == null ? Optional.empty() : book.add(farm, member, task, cattle, kind, points, reason, day, null);
    }

    /**
     * Awards +1 point when the owner approves a worker's self-reported "Việc khác", capped at 3 per worker per day.
     * Caller holds the farm lock so the daily cap check and insert run atomically.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    Optional<UUID> awardOtherWork(UUID farm, UUID member, UUID task, UUID cattle, LocalDate day) {
        if (member == null || day == null) return Optional.empty();
        if (book.countKindOnDay(farm, member, OTHER_WORK_OK, day) >= OTHER_WORK_DAILY_CAP) return Optional.empty();
        return book.add(farm, member, task, cattle, OTHER_WORK_OK, 1, "Chủ trại duyệt việc khác", day, null);
    }

    /** Undoes an earlier line of the work (a held reading the re-check proved right): a new line of the opposite sign. */
    @Transactional(propagation = Propagation.MANDATORY)
    void reverse(UUID farm, UUID member, UUID task, UUID cattle, String undone, String kind, int points, String reason,
                 LocalDate day) {
        book.line(farm, task, undone).ifPresent(old -> book.add(farm, member, task, cattle, kind, points, reason, day, old));
    }

    @Transactional(readOnly = true)
    public List<MemberPoints> month(UUID farm, YearMonth month) {
        guard.authorize(farm, false);
        boolean owner = tenant.getRole() == FarmRole.FARM_OWNER;
        return book.month(farm, month, owner ? null : tenant.getMembershipId());
    }

    /** Urgent readings the owner has not decided two hours after they were sent: the owners are reminded, once. */
    @Transactional
    public void remindUrgent(LocalDateTime now, int limit) {
        for (UUID[] waiting : book.urgentWaiting(now.minusHours(RecheckService.DUE_HOURS), limit))
            notifications.urgentWaiting(waiting[0], waiting[1]);
    }

    /**
     * The owner excuses a work's lateness, with why (design: Luồng làm việc được giao, mục 07): a late line already
     * charged is given back by a line reversing it, and the late scan leaves the work alone. Once per work.
     */
    @Transactional
    public Spec excuseLate(UUID farm, UUID task, LateExcuseRequest r) {
        UUID actor = guard.lock(farm, true);
        if (specs.spec(farm, task).isEmpty()) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Work task not found");
        String note = r.note() == null || r.note().isBlank() ? null : r.note().strip();
        if (r.reason().equals("OTHER") && note == null) throw new AppException(ErrorCode.INVALID_INPUT, "A reason is required");
        if (!specs.excuseLate(farm, task, r.reason(), note, actor))
            throw new AppException(ErrorCode.CONFLICT, "The work's lateness is already excused");
        String why = "Miễn tính trễ: " + (note == null ? EXCUSES.get(r.reason())
                : r.reason().equals("OTHER") ? note : EXCUSES.get(r.reason()) + " · " + note);
        book.lateCharge(farm, task).ifPresent(c -> book.add(farm, c.member(), task, null, LATE_EXCUSED, -c.points(),
                why.length() > 200 ? why.substring(0, 200) : why, c.day(), c.id()));
        return specs.spec(farm, task).orElseThrow();
    }

    /**
     * Work judged at a moment instead of by the next scan, which would not see it any more: handed in after its end, or
     * moved to a lot's new keeper (bàn giao lô #17, the plan ran from the lot's first day). Its keeper then is charged
     * once, as the scan would; nobody after them is. Caller holds the farm lock, before the work changes hands or state.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void chargeIfLateAt(UUID farm, UUID task, LocalDateTime at) {
        book.lateAt(farm, task, at).ifPresent(this::charge);
    }

    /**
     * Lateness of work handed in now but done at {@code doneAt}: done after its due time, charged as the scan would;
     * done in time, a lateness the scan charged while the hand-in waited for signal is excused (a ledger line, the
     * charge stays). Caller holds the farm lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settleLateness(UUID farm, UUID task, LocalDateTime doneAt, LocalDateTime due) {
        if (due == null || doneAt.isAfter(due)) {
            chargeIfLateAt(farm, task, doneAt);
            return;
        }
        var charge = book.lateCharge(farm, task);
        if (charge.isEmpty() || !specs.excuseLate(farm, task, OFFLINE_ON_TIME, null, null)) return;
        var c = charge.get();
        book.add(farm, c.member(), task, null, LATE_EXCUSED, -c.points(), "Miễn tính trễ: " + EXCUSES.get(OFFLINE_ON_TIME),
                c.day(), c.id());
    }

    /**
     * Khách chưa tới: a sale ticket's Cân & giao bò not done by the end of the buyer's day is excused on its own (its
     * time was the buyer's) and its owners are told, once.
     */
    @Transactional
    public int markBuyerLate(LocalDateTime now, int limit) {
        int marked = 0;
        for (UUID[] late : book.buyerLate(now, limit)) {
            if (!specs.excuseLate(late[0], late[1], BUYER_LATE, null, null)) continue;
            notifications.buyerLate(late[0], late[1]);
            marked++;
        }
        return marked;
    }

    /** One pass of the late scan: −2 for urgent work past its time, −1 for any other, once per work. */
    @Transactional
    public int chargeLate(LocalDateTime now, int limit) {
        int written = 0;
        for (var late : book.late(now, limit)) if (charge(late)) written++;
        return written;
    }

    /** −2 for urgent work, −1 for any other; false when a line was already written. */
    private boolean charge(WorkerPointsRepository.Late late) {
        boolean urgent = late.urgent();
        return book.add(late.farm(), late.member(), late.task(), null, urgent ? LATE_URGENT : LATE_NORMAL, urgent ? -2 : -1,
                urgent ? "Việc khẩn quá hạn" : "Việc quá hạn", late.day(), null).isPresent();
    }
}
