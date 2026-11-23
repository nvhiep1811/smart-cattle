package com.smartcattle.core_service.domain.fieldrequest.service;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantAccessPolicy;
import com.smartcattle.core_service.domain.cattle.dto.CattleDtos.MovementRequest;
import com.smartcattle.core_service.common.command.FarmCommandGuard;
import com.smartcattle.core_service.domain.cattle.service.CattleService;
import com.smartcattle.core_service.domain.farm.entity.FarmMembership;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.AssignRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CattleRef;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CreateRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.CloseRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Decision;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.FieldRequestView;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Filter;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.NoteRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.RecordRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.RejectRequest;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Status;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Type;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.Urgency;
import com.smartcattle.core_service.domain.fieldrequest.dto.FieldRequestDtos.VersionRequest;
import com.smartcattle.core_service.domain.fieldrequest.repository.FieldRequestRepository;
import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskLifecycleService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskTitles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

/**
 * Worker → owner requests. Decisions reuse the owner-only commands that already exist (work task creation and
 * cattle movement) inside the same transaction and farm lock, so no authority is widened.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class FieldRequestService implements com.smartcattle.core_service.domain.operations.spi.AcceptedMoveEffects {
    private static final int MAX_CATTLE = 20;
    private final FarmCommandGuard guard;
    private final TenantAccessPolicy access;
    private final FieldRequestRepository requests;
    private final FieldRequestNotificationPublisher notifications;
    private final WorkTaskLifecycleService workTasks;
    private final CattleService cattle;
    private final OperationsClock clock;
    private final com.smartcattle.core_service.domain.operations.acceptance.AcceptanceService acceptance;

    public FieldRequestView create(UUID farm, String key, CreateRequest r) {
        return guard.execute(farm, false, "POST", "/field-requests", key, r, FieldRequestView.class, () -> {
            FarmMembership member = access.require(farm, false);
            List<CattleRef> herd = validate(farm, r);
            UUID id = UUID.randomUUID();
            requests.insert(id, farm, member.getUser().getId(), member.getId(), r, herd);
            notifications.created(farm, id);
            return requests.get(farm, id);
        });
    }

    @Transactional(readOnly = true)
    public PageResponse<FieldRequestView> list(UUID farm, Filter filter, int page, int size) {
        PageResponse.validate(page, size);
        FarmMembership member = require(farm);
        UUID requester = filter.mine() || member.getFarmRole() != FarmRole.FARM_OWNER ? member.getUser().getId() : null;
        return PageResponse.of(requests.list(farm, filter, requester, page, size), page, size,
                requests.count(farm, filter, requester));
    }

    @Transactional(readOnly = true)
    public FieldRequestView get(UUID farm, UUID id) {
        FarmMembership member = require(farm);
        FieldRequestView view = requests.get(farm, id);
        if (member.getFarmRole() != FarmRole.FARM_OWNER && !view.requestedBy().equals(member.getUser().getId()))
            throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Field request not found");
        return view;
    }

    public FieldRequestView assign(UUID farm, UUID id, String key, AssignRequest r) {
        return guard.execute(farm, true, "POST", "/field-requests/" + id + "/assign", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, true);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            movable(v);
            state(v.status() == Status.PENDING, "Only pending requests can be assigned");
            state(v.alreadyMovedAt() == null, "The cattle were already moved; record the move instead");
            invalid(r.assignedMembershipId() == null || r.scheduledAt() == null || r.busyUntil() == null,
                    "assignedMembershipId, scheduledAt and busyUntil are required");
            invalid(r.note() != null && r.note().length() > 500, "note is too long");
            String title = WorkTaskTitles.move(v.cattle().stream().map(CattleRef::code).toList(), v.toBarnName());
            String description = WorkTaskTitles.from(v.cattle().stream().map(CattleRef::fromBarnName).toList(),
                    (v.type() == Type.ISOLATION ? "Cách ly · " : "") + "Yêu cầu của " + v.requesterName() + ": " + v.reason())
                    + (r.note() == null || r.note().isBlank() ? "" : "\nChủ trại: " + r.note().strip());
            var task = workTasks.create(farm, "field-request:" + id + ":assign", new WorkTaskDtos.CreateRequest(
                    title, description, r.scheduledAt(),
                    r.dueAt() == null ? r.busyUntil() : r.dueAt(), r.priority() == null ? priority(v.urgency()) : r.priority(),
                    r.assignedMembershipId(), r.busyUntil()));
            // A move like any other: the worker's hand-in shows the cows in the barn, the owner's acceptance moves them.
            acceptance.attachMove(farm, task.id(), v.toBarnId(), v.cattle().stream().map(CattleRef::cattleId).toList());
            requests.decide(farm, id, v.version(), Status.ASSIGNED, Decision.ASSIGN_TASK, blank(r.note()), actor, task.id(), null);
            notifications.decided(farm, id);
            return requests.get(farm, id);
        });
    }

    @Override
    public void moveAccepted(UUID farm, UUID task, LocalDateTime at, UUID owner) {
        UUID[] id = new UUID[1];
        requests.assignedByTask(farm, task, v -> id[0] = v).ifPresent(version -> {
            requests.decide(farm, id[0], version[0], Status.COMPLETED, Decision.ASSIGN_TASK, null, owner, null, at);
            notifications.decided(farm, id[0]);
        });
    }

    public FieldRequestView record(UUID farm, UUID id, String key, RecordRequest r) {
        return guard.execute(farm, true, "POST", "/field-requests/" + id + "/record", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, true);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            movable(v);
            state(v.status() == Status.PENDING || v.status() == Status.ASSIGNED, "Request is already closed");
            LocalDateTime movedAt = r.movedAt() != null ? r.movedAt() : v.alreadyMovedAt();
            if (v.status() == Status.ASSIGNED) {
                LocalDateTime completedAt = requests.taskCompletedAt(farm, v.workTaskId());
                state(completedAt != null, "The assigned work is not completed yet");
                if (movedAt == null) movedAt = completedAt;
            }
            if (movedAt == null) movedAt = clock.now();
            invalid(movedAt.isAfter(clock.now()), "movedAt cannot be in the future");
            String reason = "Yêu cầu hiện trường: " + v.reason();
            for (CattleRef c : v.cattle()) {
                cattle.move(farm, c.cattleId(), "field-request:" + id + ":" + c.cattleId(),
                        new MovementRequest(v.toBarnId(), movedAt, reason.length() > 1000 ? reason.substring(0, 1000) : reason));
            }
            requests.decide(farm, id, v.version(), Status.COMPLETED, Decision.RECORD, null, actor, null, movedAt);
            notifications.decided(farm, id);
            return requests.get(farm, id);
        });
    }

    public FieldRequestView order(UUID farm, UUID id, String key, NoteRequest r) {
        return guard.execute(farm, true, "POST", "/field-requests/" + id + "/order", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, true);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            state(v.type() == Type.SUPPLY, "Only supply requests can be ordered");
            state(v.status() == Status.PENDING, "Only pending requests can be ordered");
            invalid(r.note() != null && r.note().length() > 500, "note is too long");
            requests.decide(farm, id, v.version(), Status.COMPLETED, Decision.ORDER, blank(r.note()), actor, null, null);
            notifications.decided(farm, id);
            return requests.get(farm, id);
        });
    }

    public FieldRequestView reject(UUID farm, UUID id, String key, RejectRequest r) {
        return guard.execute(farm, true, "POST", "/field-requests/" + id + "/reject", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, true);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            state(v.status() == Status.PENDING, "Only pending requests can be rejected");
            invalid(r.reason() == null || r.reason().isBlank() || r.reason().length() > 500, "reason (1..500) is required");
            requests.decide(farm, id, v.version(), Status.REJECTED, Decision.REJECT, r.reason().strip(), actor, null, null);
            notifications.decided(farm, id);
            return requests.get(farm, id);
        });
    }

    public FieldRequestView cancel(UUID farm, UUID id, String key, VersionRequest r) {
        return guard.execute(farm, false, "POST", "/field-requests/" + id + "/cancel", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, false);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            if (!v.requestedBy().equals(actor)) throw new AppException(ErrorCode.RESOURCE_NOT_FOUND, "Field request not found");
            state(v.status() == Status.PENDING, "Only pending requests can be cancelled");
            requests.decide(farm, id, v.version(), Status.CANCELLED, Decision.CANCEL, null, actor, null, null);
            return requests.get(farm, id);
        });
    }

    /** Explicit owner reconciliation, never a movement or task-completion command. */
    public FieldRequestView close(UUID farm, UUID id, String key, CloseRequest r) {
        return guard.execute(farm, true, "POST", "/field-requests/" + id + "/close", key, r, FieldRequestView.class, () -> {
            UUID actor = guard.authorize(farm, true);
            FieldRequestView v = current(farm, id, r == null ? null : r.expectedVersion());
            state(v.status() == Status.ASSIGNED, "Only assigned requests can be closed");
            invalid(r.reason() == null || r.reason().isBlank() || r.reason().length() > 500,
                    "reason (1..500) is required");
            requests.closeAssigned(farm, id, v.version(), actor, r.reason().strip());
            return requests.get(farm, id);
        });
    }

    private List<CattleRef> validate(UUID farm, CreateRequest r) {
        invalid(r == null || r.type() == null || r.urgency() == null, "type and urgency are required");
        invalid(r.reason() == null || r.reason().isBlank() || r.reason().length() > 500, "reason (1..500) is required");
        if (r.type() == Type.SUPPLY) {
            invalid(r.cattleIds() != null && !r.cattleIds().isEmpty() || r.toBarnId() != null || r.alreadyMovedAt() != null,
                    "Supply requests carry no cattle, barn or move time");
            invalid(r.supplyName() == null || r.supplyName().isBlank() || r.supplyName().length() > 120, "supplyName (1..120) is required");
            invalid(r.supplyUnit() == null || r.supplyUnit().isBlank() || r.supplyUnit().length() > 20, "supplyUnit (1..20) is required");
            invalid(r.supplyQuantity() == null || r.supplyQuantity().signum() <= 0 || r.supplyQuantity().scale() > 2
                    || r.supplyQuantity().compareTo(new BigDecimal("100000")) > 0, "supplyQuantity must be 0.01..100000");
            return List.of();
        }
        invalid(r.supplyName() != null || r.supplyQuantity() != null || r.supplyUnit() != null, "Move requests carry no supply fields");
        invalid(r.cattleIds() == null || r.cattleIds().isEmpty() || r.cattleIds().size() > MAX_CATTLE
                || r.cattleIds().contains(null) || new HashSet<>(r.cattleIds()).size() != r.cattleIds().size(),
                "cattleIds must list 1.." + MAX_CATTLE + " distinct cattle");
        invalid(r.toBarnId() == null || !requests.activeBarn(farm, r.toBarnId()), "toBarnId must be an active barn of this farm");
        List<CattleRef> herd = requests.activeCattle(farm, r.cattleIds());
        invalid(herd.size() != r.cattleIds().size(), "Every cattle must be active in this farm");
        state(herd.stream().noneMatch(c -> r.toBarnId().equals(c.fromBarnId())), "Cattle is already in the target barn");
        if (r.alreadyMovedAt() != null) {
            LocalDateTime now = clock.now();
            invalid(r.alreadyMovedAt().isAfter(now) || r.alreadyMovedAt().isBefore(now.minusDays(7)),
                    "alreadyMovedAt must be within the last 7 days");
        }
        return herd;
    }

    private FieldRequestView current(UUID farm, UUID id, Long expectedVersion) {
        invalid(expectedVersion == null, "expectedVersion is required");
        FieldRequestView v = requests.lock(farm, id);
        state(v.version() == expectedVersion, "Field request changed; reload and try again");
        return v;
    }

    private FarmMembership require(UUID farm) {
        invalid(farm == null, "X-Farm-Id is required");
        return access.require(farm, false);
    }

    private static void movable(FieldRequestView v) {
        state(v.type() != Type.SUPPLY, "Supply requests have no cattle to move");
    }

    private static Priority priority(Urgency urgency) {
        return switch (urgency) { case URGENT -> Priority.URGENT; case HIGH -> Priority.HIGH; case NORMAL -> Priority.NORMAL; };
    }

    private static String blank(String note) {
        return note == null || note.isBlank() ? null : note.strip();
    }

    private static void invalid(boolean failed, String message) {
        if (failed) throw new AppException(ErrorCode.INVALID_INPUT, message);
    }

    private static void state(boolean ok, String message) {
        if (!ok) throw new AppException(ErrorCode.CONFLICT, message);
    }
}
