package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.care.CareDtos.Priority;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingState;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

/** Internal, typed work mutation. Only the repository knows database column names. */
final class WorkTaskPatch {
    enum Field {
        TITLE, DESCRIPTION, SCHEDULED_AT, DUE_AT, PRIORITY, ASSIGNED_MEMBERSHIP_ID, STATUS,
        PROGRESS_PERCENT, PROGRESS_NOTE, RESULT, CANCELLATION_REASON, STARTED_AT, COMPLETED_AT,
        TIME_SLOT_ID, TIMING_STATE, PLANNED_STARTS_AT, PLANNED_ENDS_AT, TIME_PLAN_VERSION, EXECUTION_ROUND_ID
    }
    record Change(Field field, Object value) { }

    private final LinkedHashSet<Field> order = new LinkedHashSet<>();
    private FieldChange<String> title = FieldChange.absent();
    private FieldChange<String> description = FieldChange.absent();
    private FieldChange<LocalDateTime> scheduledAt = FieldChange.absent();
    private FieldChange<LocalDateTime> dueAt = FieldChange.absent();
    private FieldChange<Priority> priority = FieldChange.absent();
    private FieldChange<UUID> assignedMembershipId = FieldChange.absent();
    private FieldChange<String> status = FieldChange.absent();
    private FieldChange<Integer> progressPercent = FieldChange.absent();
    private FieldChange<String> progressNote = FieldChange.absent();
    private FieldChange<String> result = FieldChange.absent();
    private FieldChange<String> cancellationReason = FieldChange.absent();
    private FieldChange<LocalDateTime> startedAt = FieldChange.absent();
    private FieldChange<LocalDateTime> completedAt = FieldChange.absent();
    private FieldChange<UUID> timeSlotId = FieldChange.absent();
    private FieldChange<TimingState> timingState = FieldChange.absent();
    private FieldChange<LocalDateTime> plannedStartsAt = FieldChange.absent();
    private FieldChange<LocalDateTime> plannedEndsAt = FieldChange.absent();
    private FieldChange<Long> timePlanVersion = FieldChange.absent();
    private FieldChange<UUID> executionRoundId = FieldChange.absent();

    WorkTaskPatch title(String value) { title=FieldChange.set(value); return mark(Field.TITLE); }
    WorkTaskPatch description(String value) { description=FieldChange.set(value); return mark(Field.DESCRIPTION); }
    WorkTaskPatch scheduledAt(LocalDateTime value) { scheduledAt=FieldChange.set(value); return mark(Field.SCHEDULED_AT); }
    WorkTaskPatch dueAt(LocalDateTime value) { dueAt=FieldChange.set(value); return mark(Field.DUE_AT); }
    WorkTaskPatch priority(Priority value) { priority=FieldChange.set(value); return mark(Field.PRIORITY); }
    WorkTaskPatch assignedMembershipId(UUID value) { assignedMembershipId=FieldChange.set(value); return mark(Field.ASSIGNED_MEMBERSHIP_ID); }
    WorkTaskPatch status(String value) { status=FieldChange.set(value); return mark(Field.STATUS); }
    WorkTaskPatch progressPercent(int value) { progressPercent=FieldChange.set(value); return mark(Field.PROGRESS_PERCENT); }
    WorkTaskPatch progressNote(String value) { progressNote=FieldChange.set(value); return mark(Field.PROGRESS_NOTE); }
    WorkTaskPatch result(String value) { result=FieldChange.set(value); return mark(Field.RESULT); }
    WorkTaskPatch cancellationReason(String value) { cancellationReason=FieldChange.set(value); return mark(Field.CANCELLATION_REASON); }
    WorkTaskPatch startedAt(LocalDateTime value) { startedAt=FieldChange.set(value); return mark(Field.STARTED_AT); }
    WorkTaskPatch completedAt(LocalDateTime value) { completedAt=FieldChange.set(value); return mark(Field.COMPLETED_AT); }
    WorkTaskPatch timeSlotId(UUID value) { timeSlotId=FieldChange.set(value); return mark(Field.TIME_SLOT_ID); }
    WorkTaskPatch timingState(TimingState value) { timingState=FieldChange.set(value); return mark(Field.TIMING_STATE); }
    WorkTaskPatch plannedStartsAt(LocalDateTime value) { plannedStartsAt=FieldChange.set(value); return mark(Field.PLANNED_STARTS_AT); }
    WorkTaskPatch plannedEndsAt(LocalDateTime value) { plannedEndsAt=FieldChange.set(value); return mark(Field.PLANNED_ENDS_AT); }
    WorkTaskPatch timePlanVersion(Long value) { timePlanVersion=FieldChange.set(value); return mark(Field.TIME_PLAN_VERSION); }
    WorkTaskPatch executionRoundId(UUID value) { executionRoundId=FieldChange.set(value); return mark(Field.EXECUTION_ROUND_ID); }

    private WorkTaskPatch mark(Field field) { order.add(field); return this; }
    boolean isEmpty() { return order.isEmpty(); }

    /** Last supplied value wins, including null; retain first-insertion write order. */
    WorkTaskPatch merge(WorkTaskPatch next) {
        for (Field field : next.order) {
            switch (field) {
                case TITLE -> title=next.title;
                case DESCRIPTION -> description=next.description;
                case SCHEDULED_AT -> scheduledAt=next.scheduledAt;
                case DUE_AT -> dueAt=next.dueAt;
                case PRIORITY -> priority=next.priority;
                case ASSIGNED_MEMBERSHIP_ID -> assignedMembershipId=next.assignedMembershipId;
                case STATUS -> status=next.status;
                case PROGRESS_PERCENT -> progressPercent=next.progressPercent;
                case PROGRESS_NOTE -> progressNote=next.progressNote;
                case RESULT -> result=next.result;
                case CANCELLATION_REASON -> cancellationReason=next.cancellationReason;
                case STARTED_AT -> startedAt=next.startedAt;
                case COMPLETED_AT -> completedAt=next.completedAt;
                case TIME_SLOT_ID -> timeSlotId=next.timeSlotId;
                case TIMING_STATE -> timingState=next.timingState;
                case PLANNED_STARTS_AT -> plannedStartsAt=next.plannedStartsAt;
                case PLANNED_ENDS_AT -> plannedEndsAt=next.plannedEndsAt;
                case TIME_PLAN_VERSION -> timePlanVersion=next.timePlanVersion;
                case EXECUTION_ROUND_ID -> executionRoundId=next.executionRoundId;
            }
            order.add(field);
        }
        return this;
    }

    UUID timeSlotIdOr(UUID current) { return timeSlotId.orElse(current); }
    TimingState timingStateOr(TimingState current) { return timingState.orElse(current); }
    LocalDateTime plannedStartsAtOr(LocalDateTime current) { return plannedStartsAt.orElse(current); }
    LocalDateTime plannedEndsAtOr(LocalDateTime current) { return plannedEndsAt.orElse(current); }
    Long timePlanVersionOr(Long current) { return timePlanVersion.orElse(current); }
    UUID executionRoundIdOr(UUID current) { return executionRoundId.orElse(current); }

    boolean differsFrom(WorkTask before) { return !changesAgainst(before).isEmpty(); }

    List<Change> changesAgainst(WorkTask before) {
        var changes = new ArrayList<Change>();
        for (Field field : order) {
            switch (field) {
                case TITLE -> add(changes,field,title,before.title());
                case DESCRIPTION -> add(changes,field,description,before.description());
                case SCHEDULED_AT -> add(changes,field,scheduledAt,before.scheduledAt());
                case DUE_AT -> add(changes,field,dueAt,before.dueAt());
                case PRIORITY -> add(changes,field,priority,before.priority());
                case ASSIGNED_MEMBERSHIP_ID -> add(changes,field,assignedMembershipId,before.assignedMembershipId());
                case STATUS -> add(changes,field,status,before.status());
                case PROGRESS_PERCENT -> add(changes,field,progressPercent,before.progressPercent());
                case PROGRESS_NOTE -> add(changes,field,progressNote,before.progressNote());
                case RESULT -> add(changes,field,result,before.result());
                case CANCELLATION_REASON -> add(changes,field,cancellationReason,before.cancellationReason());
                case STARTED_AT -> add(changes,field,startedAt,before.startedAt());
                case COMPLETED_AT -> add(changes,field,completedAt,before.completedAt());
                case TIME_SLOT_ID -> add(changes,field,timeSlotId,before.timeSlotId());
                case TIMING_STATE -> add(changes,field,timingState,before.timingState());
                case PLANNED_STARTS_AT -> add(changes,field,plannedStartsAt,before.plannedStartsAt());
                case PLANNED_ENDS_AT -> add(changes,field,plannedEndsAt,before.plannedEndsAt());
                case TIME_PLAN_VERSION -> add(changes,field,timePlanVersion,before.timePlanVersion());
                case EXECUTION_ROUND_ID -> add(changes,field,executionRoundId,before.executionRoundId());
            }
        }
        return List.copyOf(changes);
    }

    private static <T> void add(List<Change> changes, Field field, FieldChange<T> change, T current) {
        if (change.differsFrom(current)) changes.add(new Change(field,change.value()));
    }
}
