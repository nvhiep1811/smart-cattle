package com.smartcattle.core_service.domain.operations.work;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.smartcattle.core_service.domain.notifications.WorkNotificationRepository;
import com.smartcattle.core_service.common.paging.PageResponse;
import com.smartcattle.core_service.common.tenant.TenantContext;
import com.smartcattle.core_service.domain.farm.entity.FarmRole;
import com.smartcattle.core_service.domain.cattle.service.CattleCommandGuard;
import com.smartcattle.core_service.domain.operations.shared.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.*;
import java.util.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table.*;
import static com.smartcattle.core_service.domain.operations.shared.OperationsRepository.values;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.sync.SyncCoreChangePublisher;
import java.sql.Timestamp;

@Service @RequiredArgsConstructor
public class WorkService {
    private final OperationsRepository repo;
    private final JdbcTemplate jdbc;
    private final CattleCommandGuard guard;
    private final TenantContext tenant;
    private final WorkNotificationRepository notifications;
    private final SyncCoreChangePublisher sync;
    @JsonIgnoreProperties(ignoreUnknown=true)
    public record WorkTask(UUID id,UUID farmId,UUID feedingScheduleId,UUID careScheduleId,UUID vaccinationScheduleId,LocalDateTime scheduledAt,
            UUID assignedMembershipId,String status,UUID createdBy,Instant createdAt,Instant updatedAt) {}
    @Transactional(readOnly=true)
    public PageResponse<WorkTask> list(UUID farm,int page,int size) {
        guard.authorize(farm,false);
        return repo.list(WORK_TASK,farm,page,size,tenant.getRole()==FarmRole.FARM_OWNER?null:tenant.getMembershipId(),WorkTask.class);
    }
    @Transactional(readOnly=true)
    public WorkTask get(UUID farm,UUID id) {
        guard.authorize(farm,false);var task=repo.get(WORK_TASK,farm,id,WorkTask.class);
        if(tenant.getRole()!=FarmRole.FARM_OWNER&&!task.assignedMembershipId().equals(tenant.getMembershipId()))throw new OperationsNotFoundException();return task;
    }
    /** Caller owns farm lock and transaction. Unassigned schedules never fabricate tasks. */
    public void occurrence(UUID farm,UUID source,boolean feed,LocalDateTime at,UUID assignee,UUID actor,String state) {
        if(assignee==null)return;
        // Backdated recording may encounter an already completed next occurrence.
        // Only a void (no remaining active result) may reopen it.
        if(feed&&state.equals("PLANNED")&&Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from daily_feed_logs where farm_id=? and schedule_id=? and occurrence_at=? and status='ACTIVE')",Boolean.class,farm,source,at))) state="COMPLETED";
        String column=feed?"feeding_schedule_id":"care_schedule_id";
        var existing=jdbc.query("select id,status,assigned_membership_id from work_tasks where farm_id=? and "+column+"=? and scheduled_at=?",
                (r,n)->new Object[]{r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class)},farm,source,at);
        if(existing.isEmpty()) {
            UUID id=UUID.randomUUID();repo.insert(WORK_TASK,values("id",id,"farm_id",farm,column,source,"scheduled_at",at,"assigned_membership_id",assignee,"created_by",actor,"status",state));
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Source occurrence "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
        } else if(!existing.getFirst()[1].equals(state)||!existing.getFirst()[2].equals(assignee)) {
            UUID id=(UUID)existing.getFirst()[0];repo.update(WORK_TASK,farm,id,values("status",state,"assigned_membership_id",assignee,"updated_at",Timestamp.from(Instant.now())));
            repo.audit(farm,actor,"RESULT_STATE",WORK_TASK,id,state);
            if(!existing.getFirst()[2].equals(assignee))notifications.assigned(farm,id);
            sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
        }
    }
    /** Only an authorized future schedule PATCH may reconcile existing cancelled occurrences.
     * Materialization remains INSERT-only. Caller holds the farm lock and transaction.
     */
    public void reconcileFeedingPatch(UUID farm,UUID source,
            ScheduleRequest schedule,LocalDateTime now,UUID actor) {
        var rows=jdbc.query("""
                select id,scheduled_at,assigned_membership_id,status from work_tasks
                where farm_id=? and feeding_schedule_id=? and scheduled_at>? order by scheduled_at limit 10001
                """,(r,n)->new WorkTask(r.getObject("id",UUID.class),farm,source,null,null,r.getObject("scheduled_at",LocalDateTime.class),
                        r.getObject("assigned_membership_id",UUID.class),r.getString("status"),null,null,null),farm,source,now);
        OperationsPolicy.valid(rows.size()<=10000,"Schedule PATCH exceeds 10000 existing future tasks");
        Map<LocalDateTime,WorkTask> existing=new HashMap<>();
        Set<LocalDateTime> desired=new TreeSet<>();
        if(schedule.assignedMembershipId()!=null)desired.add(schedule.startDate().atTime(schedule.scheduledTime()));
        for(var task:rows) {
            existing.put(task.scheduledAt(),task);
            if(task.status().equals("COMPLETED"))continue;
            var date=task.scheduledAt().toLocalDate();
            if(schedule.assignedMembershipId()!=null&&!date.isBefore(schedule.startDate())
                    &&(schedule.endDate()==null||!date.isAfter(schedule.endDate())))desired.add(date.atTime(schedule.scheduledTime()));
        }
        OperationsPolicy.valid(desired.size()<=10000,"Schedule PATCH exceeds 10000 replacement occurrences");
        for(var task:rows) {
            if(task.status().equals("COMPLETED"))continue;
            boolean retained=desired.contains(task.scheduledAt());
            String state=retained?"PLANNED":"CANCELLED";
            UUID assignee=retained?schedule.assignedMembershipId():task.assignedMembershipId();
            if(!state.equals(task.status())||!assignee.equals(task.assignedMembershipId())) {
                repo.update(WORK_TASK,farm,task.id(),values("status",state,"assigned_membership_id",assignee,"updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"SCHEDULE_RECONCILE",WORK_TASK,task.id(),
                        task.status()+"/"+task.assignedMembershipId()+" -> "+state+"/"+assignee);
                if(!assignee.equals(task.assignedMembershipId()))notifications.assigned(farm,task.id());
                sync.workTask(actor,repo.get(WORK_TASK,farm,task.id(),WorkTask.class));
            }
        }
        for(var at:desired) {
            // Preserve the source/time identity, including completed history, if it exists.
            if(!existing.containsKey(at))occurrence(farm,source,true,at,schedule.assignedMembershipId(),actor,"PLANNED");
        }
    }
    /** One mutable aggregate task per vaccination schedule; caller holds farm lock and transaction.
     * Target/result history is immutable, but adding pending targets can reopen this aggregate.
     */
    public void vaccinationProgress(UUID farm,UUID source,LocalDateTime at,UUID assignee,UUID actor,String state) {
        if(assignee==null)return;
        var rows=jdbc.query("select id,status,assigned_membership_id,scheduled_at from work_tasks where farm_id=? and vaccination_schedule_id=?",
                (r,n)->new Object[]{r.getObject(1,UUID.class),r.getString(2),r.getObject(3,UUID.class),r.getObject(4,LocalDateTime.class)},farm,source);
        if(rows.isEmpty()) {
            UUID id=UUID.randomUUID();
            repo.insert(WORK_TASK,values("id",id,"farm_id",farm,"vaccination_schedule_id",source,"scheduled_at",at,"assigned_membership_id",assignee,"created_by",actor,"status",state));
            repo.audit(farm,actor,"CREATE",WORK_TASK,id,"Vaccination aggregate "+state);
            notifications.assigned(farm,id);sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
        } else {
            var old=rows.getFirst();
            if(!state.equals(old[1])||!assignee.equals(old[2])||!at.equals(old[3])) {
                UUID id=(UUID)old[0];
                repo.update(WORK_TASK,farm,id,values("status",state,"assigned_membership_id",assignee,"scheduled_at",at,"updated_at",Timestamp.from(Instant.now())));
                repo.audit(farm,actor,"VACCINATION_PROGRESS",WORK_TASK,id,old[1]+" -> "+state);
                if(!assignee.equals(old[2]))notifications.assigned(farm,id);
                sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));
            }
        }
    }
    public void cancelPending(UUID farm,UUID source,boolean feed,UUID actor) {
        var ids=jdbc.query("select id from work_tasks where farm_id=? and "+(feed?"feeding_schedule_id":"care_schedule_id")+"=? and status='PLANNED'",(r,n)->r.getObject(1,UUID.class),farm,source);
        for(UUID id:ids) {repo.update(WORK_TASK,farm,id,values("status","CANCELLED","updated_at",Timestamp.from(Instant.now())));repo.audit(farm,actor,"CANCEL",WORK_TASK,id,"Source schedule changed");sync.workTask(actor,repo.get(WORK_TASK,farm,id,WorkTask.class));}
    }
}
