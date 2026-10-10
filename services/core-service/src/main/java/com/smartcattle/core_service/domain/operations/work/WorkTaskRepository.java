package com.smartcattle.core_service.domain.operations.work;

import com.smartcattle.core_service.domain.operations.shared.OperationsRepository;
import com.smartcattle.core_service.domain.operations.work.WorkService.WorkTask;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.Filter;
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
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import static com.smartcattle.core_service.domain.operations.shared.OperationsPolicy.available;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.WORK_TASK;

/** Work-task-only optimistic writes. Caller holds the farm lock. */
@Repository
@RequiredArgsConstructor
public class WorkTaskRepository {
    private final OperationsRepository operations;
    private final JdbcTemplate jdbc;
    private final JsonMapper rows=JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();

    public WorkTask get(UUID farm,UUID id) { return operations.get(WORK_TASK,farm,id,WorkTask.class); }

    public List<WorkTask> feedingAfter(UUID farm,UUID source,LocalDateTime after) {
        return jdbc.query("select row_to_json(t)::text from work_tasks t where farm_id=? and feeding_schedule_id=? and scheduled_at>? order by scheduled_at limit 10001",
                (r,n)->rows.readValue(r.getString(1),WorkTask.class),farm,source,after);
    }
    public PageResponse<WorkTask> list(UUID farm,int page,int size,UUID assignee,Filter filter) {
        PageResponse.validate(page,size);var args=new ArrayList<Object>();args.add(farm);String where=" where farm_id=?";
        if(assignee!=null){where+=" and assigned_membership_id=?";args.add(assignee);}
        if(filter.status()!=null){where+=" and status=?";args.add(filter.status().name());}
        if(filter.sourceType()!=null){where+=" and source_type=?";args.add(filter.sourceType().name());}
        if(filter.from()!=null){where+=" and scheduled_at>=?";args.add(filter.from());}
        if(filter.to()!=null){where+=" and scheduled_at<=?";args.add(filter.to());}
        long total=jdbc.queryForObject("select count(*) from work_tasks"+where,Long.class,args.toArray());
        args.add(size);args.add((long)page*size);
        var result=jdbc.query("select row_to_json(t)::text from work_tasks t"+where+" order by created_at,id limit ? offset ?",
                (r,n)->rows.readValue(r.getString(1),WorkTask.class),args.toArray());
        return PageResponse.of(result,page,size,total);
    }

    @Transactional(propagation=Propagation.MANDATORY)
    public WorkTask update(UUID farm,WorkTask before,Map<String,Object> requested) {
        available(farm.equals(before.farmId()),"Task outside current farm");
        var changes=new LinkedHashMap<String,Object>();
        requested.forEach((key,value)->{ if(!Objects.equals(current(before,key),value)) changes.put(key,value); });
        available(!changes.isEmpty(),"No work task changes");
        available(before.version()<Long.MAX_VALUE,"Work task version exhausted");
        var args=new ArrayList<>(changes.values());
        args.add(Timestamp.from(Instant.now()));args.add(farm);args.add(before.id());args.add(before.version());
        int changed=jdbc.update("update work_tasks set "+String.join(",",changes.keySet().stream().map(k->k+"=?").toList())+
                ",updated_at=?,version=version+1 where farm_id=? and id=? and version=?",args.toArray());
        available(changed==1,"Work task version conflict");
        return get(farm,before.id());
    }

    private Object current(WorkTask task,String key) {
        return switch(key) {
            case "title" -> task.title();
            case "description" -> task.description();
            case "scheduled_at" -> task.scheduledAt();
            case "due_at" -> task.dueAt();
            case "priority" -> task.priority()==null?null:task.priority().name();
            case "assigned_membership_id" -> task.assignedMembershipId();
            case "status" -> task.status();
            case "progress_percent" -> task.progressPercent();
            case "progress_note" -> task.progressNote();
            case "result" -> task.result();
            case "cancellation_reason" -> task.cancellationReason();
            case "started_at" -> task.startedAt();
            case "completed_at" -> task.completedAt();
            case "time_slot_id" -> task.timeSlotId();
            case "timing_state" -> task.timingState() == null ? null : task.timingState().name();
            case "planned_starts_at" -> task.plannedStartsAt();
            case "planned_ends_at" -> task.plannedEndsAt();
            case "time_plan_version" -> task.timePlanVersion();
            case "execution_round_id" -> task.executionRoundId();
            default -> throw new IllegalArgumentException("Not a writable work task column");
        };
    }
}
