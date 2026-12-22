package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Filter;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Window;
import com.smartcattle.core_service.common.paging.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;

/** Work-task-only optimistic writes. Caller holds the farm lock. */
@Repository
@RequiredArgsConstructor
public class WorkTaskRepository {
    private final OperationsRepository operations;
    private final JdbcTemplate jdbc;
    private final JsonMapper rows=JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    public WorkTask get(UUID farm,UUID id) { return operations.getWorkTask(farm,id); }

    /** A task with an acceptance spec is finished by the owner's review, not by its assignee alone. */
    public boolean reviewed(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from work_task_specs where farm_id=? and work_task_id=?)",Boolean.class,farm,id));
    }
    /** Handed in and waiting for the owner's review: it is decided before it is cancelled, moved or given to another. */
    public boolean awaitingReview(UUID farm,UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from work_task_specs where farm_id=? and work_task_id=? and review_state='SUBMITTED')",Boolean.class,farm,id));
    }
    /** The assignee's report that the work cannot be done is answered once the owner moves the work or gives it to another. */
    public void clearBlocked(UUID farm,UUID id) {
        jdbc.update("update work_task_specs set blocked_reason=null,blocked_note=null,blocked_at=null,updated_at=now() where farm_id=? and work_task_id=? and blocked_reason is not null",farm,id);
    }

    public boolean activeFeedingResultExists(UUID farm,UUID source,LocalDateTime at) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at=? and status='ACTIVE')",Boolean.class,farm,source,at));
    }
    public List<UUID> sourceOccurrenceIds(UUID farm,SourceType type,UUID source,LocalDateTime at) {
        return jdbc.query("select id from work_tasks where farm_id=? and "+occurrenceColumn(type)+"=? and scheduled_at=?",
                (r,n)->r.getObject(1,UUID.class),farm,source,at);
    }
    public List<UUID> vaccinationTaskIds(UUID farm,UUID source) {
        return jdbc.query("select id from work_tasks where farm_id=? and vaccination_schedule_id=?",
                (r,n)->r.getObject(1,UUID.class),farm,source);
    }
    public List<UUID> pendingSourceTaskIds(UUID farm,SourceType type,UUID source) {
        return jdbc.query("select id from work_tasks where farm_id=? and "+occurrenceColumn(type)+"=? and status in ('PLANNED','IN_PROGRESS')",
                (r,n)->r.getObject(1,UUID.class),farm,source);
    }
    private String occurrenceColumn(SourceType type) {
        return switch(type) {
            case FEEDING -> "feeding_schedule_id";
            case CARE -> "care_schedule_id";
            default -> throw new IllegalArgumentException("Expected feeding or care occurrence");
        };
    }
    public void reserveInitialTiming(UUID farm,UUID id,UUID slot,Window window,long version) {
        jdbc.update("update work_tasks set time_slot_id=?,timing_state='RESERVED',planned_starts_at=?,planned_ends_at=?,time_plan_version=? where farm_id=? and id=?",
                slot,window.startsAt(),window.endsAt(),version,farm,id);
    }
    public String currentActorRole(UUID farm,UUID actor) {
        return jdbc.queryForObject("""
                select m.farm_role from farm_memberships m join users u on u.id=m.user_id
                join farms f on f.id=m.farm_id where m.farm_id=? and m.user_id=?
                and m.status='ACTIVE' and u.enabled=true and f.status='ACTIVE'
                """,String.class,farm,actor);
    }

    public List<WorkTask> feedingAfter(UUID farm,UUID source,LocalDateTime after) {
        return jdbc.query("select row_to_json(t)::text from work_tasks t where farm_id=? and feeding_schedule_id=? and scheduled_at>? order by scheduled_at limit 10001",
                (r,n)->rows.readValue(r.getString(1),WorkTask.class),farm,source,after);
    }
    /** Whether the task is shared with this member as a keeper of its lot (they may do it like its assignee). */
    public boolean sharedWith(UUID farm,UUID task,UUID member) {
        return member!=null&&Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from work_task_specs where farm_id=? and work_task_id=? and ?=any(helper_membership_ids))",
                Boolean.class,farm,task,member));
    }
    public PageResponse<WorkTask> list(UUID farm,int page,int size,UUID assignee,Filter filter) {
        return list(farm,page,size,assignee,filter,null);
    }
    PageResponse<WorkTask> list(UUID farm,int page,int size,UUID assignee,Filter filter,WorkService.Agenda agenda) {
        PageResponse.validate(page,size);var args=new ArrayList<Object>();args.add(farm);String where=" where farm_id=?";
        // A worker's work: assigned to them, or shared with them as a lot's second keeper.
        if(assignee!=null){where+=" and (assigned_membership_id=? or id in (select work_task_id from work_task_specs where farm_id=? and ?=any(helper_membership_ids)))";
            args.add(assignee);args.add(farm);args.add(assignee);}
        if(filter.status()!=null){where+=" and status=?";args.add(filter.status().name());}
        if(filter.sourceType()!=null){where+=" and source_type=?";args.add(filter.sourceType().name());}
        if(filter.from()!=null){where+=" and scheduled_at>=?";args.add(filter.from());}
        if(filter.to()!=null){where+=agenda!=null?" and scheduled_at<?":" and scheduled_at<=?";args.add(filter.to());}
        String order="created_at,id";
        if(agenda!=null) {
            where+=" and status in ('PLANNED','IN_PROGRESS')";
            order="scheduled_at,id";
            if(agenda.overdue()) {
                where+=" and due_at is not null and due_at<?";
                args.add(agenda.now());
                order="due_at,scheduled_at,id";
            }
            if(agenda.priority()) {
                order="case priority when 'URGENT' then 1 when 'HIGH' then 2 when 'NORMAL' then 3 when 'LOW' then 4 else 5 end,"+order;
            }
        }
        long total=jdbc.queryForObject("select count(*) from work_tasks"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var result=jdbc.query("select row_to_json(t)::text from work_tasks t"+where+" order by "+order+" limit ? offset ?",
                (r,n)->rows.readValue(r.getString(1),WorkTask.class),args.toArray());
        return PageResponse.of(result,page,size,total);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask update(UUID farm,WorkTask before,WorkTaskPatch requested) {
        available(farm.equals(before.farmId()),"Task outside current farm");
        var changes=new LinkedHashMap<String,Object>();
        requested.changesAgainst(before).forEach(change -> changes.put(column(change.field()),sqlValue(change.value())));
        available(!changes.isEmpty(),"No work task changes");
        available(before.version()<Long.MAX_VALUE,"Work task version exhausted");
        var args=new ArrayList<>(changes.values());
        args.add(Timestamp.from(Instant.now()));args.add(farm);args.add(before.id());args.add(before.version());
        int changed=jdbc.update("update work_tasks set "+String.join(",",changes.keySet().stream().map(k->k+"=?").toList())+
                ",updated_at=?,version=version+1 where farm_id=? and id=? and version=?",args.toArray());
        available(changed==1,"Work task version conflict");
        return get(farm,before.id());
    }

    private String column(WorkTaskPatch.Field field) {
        return switch(field) {
            case TITLE -> "title";
            case DESCRIPTION -> "description";
            case SCHEDULED_AT -> "scheduled_at";
            case DUE_AT -> "due_at";
            case PRIORITY -> "priority";
            case ASSIGNED_MEMBERSHIP_ID -> "assigned_membership_id";
            case STATUS -> "status";
            case PROGRESS_PERCENT -> "progress_percent";
            case PROGRESS_NOTE -> "progress_note";
            case RESULT -> "result";
            case CANCELLATION_REASON -> "cancellation_reason";
            case STARTED_AT -> "started_at";
            case COMPLETED_AT -> "completed_at";
            case TIME_SLOT_ID -> "time_slot_id";
            case TIMING_STATE -> "timing_state";
            case PLANNED_STARTS_AT -> "planned_starts_at";
            case PLANNED_ENDS_AT -> "planned_ends_at";
            case TIME_PLAN_VERSION -> "time_plan_version";
            case EXECUTION_ROUND_ID -> "execution_round_id";
        };
    }

    private Object sqlValue(Object value) { return value instanceof Enum<?> item ? item.name() : value; }
}
