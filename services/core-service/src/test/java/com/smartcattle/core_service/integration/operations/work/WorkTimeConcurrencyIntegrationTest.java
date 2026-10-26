package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.operations.work.MaterializeService;
import com.smartcattle.core_service.domain.operations.work.MaterializeDtos.MaterializeRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeRepository;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class WorkTimeConcurrencyIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    @Autowired WorkTimeService times;
    @Autowired FeedService feeds;
    @Autowired MaterializeService materializer;
    @Autowired WorkTimeRepository timeRepository;
    private Fixture owned;
    private Fixture committedFixture() {
        owned=new TransactionTemplate(transactions).execute(tx->fixture());return owned;
    }
    @AfterEach void removeOwnedFixture() {
        if(owned==null)return;
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",owned.farm());
            jdbc.update("delete from work_time_slots where farm_id=?",owned.farm());
            jdbc.update("delete from work_time_plan_history where farm_id=?",owned.farm());
            jdbc.update("delete from work_time_plans where farm_id=?",owned.farm());
            jdbc.update("delete from work_execution_rounds where farm_id=?",owned.farm());
            jdbc.update("delete from work_tasks where farm_id=?",owned.farm());
            jdbc.update("delete from feeding_schedules where farm_id=?",owned.farm());
            jdbc.update("delete from feed_types where farm_id=?",owned.farm());
            cleanup(owned);
        });
    }
    private String assign(Fixture f,CountDownLatch start) {
        try {
            if(!start.await(10,TimeUnit.SECONDS))throw new AssertionError("Race did not start");
            return as(f.owner(),()->{
                try {
                    lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(Map.of(
                            "title","Race","scheduledAt","2090-01-01T10:00","busyUntil","2090-01-01T11:00","dueAt","2090-01-01T12:00","priority","NORMAL","assignedMembershipId",f.workerMember()))));
                    return "APPLIED";
                }catch(WorkTimeConflictException e){return e.detail().reason().name();}
            });
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
    }
    @Test void concurrentPlannedAssignmentsHaveExactlyOneCommittedWinner() throws Exception {
        var f=committedFixture();var start=new CountDownLatch(1);
        try(var executor=Executors.newFixedThreadPool(2)) {
            var a=executor.submit(()->assign(f,start));var b=executor.submit(()->assign(f,start));start.countDown();
            assertThat(List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))).containsExactlyInAnyOrder("APPLIED","OVERLAP");
        }
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=? and state='RESERVED'",Integer.class,f.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }
    private List<String> orderedRace(Fixture f,Supplier<?> firstAction,Supplier<?> secondAction) throws Exception {
        var held=new CountDownLatch(1);var release=new CountDownLatch(1);var entered=new CountDownLatch(1);
        var firstPid=new AtomicInteger();var secondPid=new AtomicInteger();
        try(var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(()->as(f.owner(),()->new TransactionTemplate(transactions).execute(tx->{
                jdbc.queryForObject("select id from farms where id=? for update",UUID.class,f.farm());
                firstPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));held.countDown();
                try {if(!release.await(10,TimeUnit.SECONDS))throw new AssertionError("Held farm lock timed out");}
                catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);}
                firstAction.get();return "APPLIED";
            })));
            try {
                assertThat(held.await(10,TimeUnit.SECONDS)).isTrue();
                var second=executor.submit(()->as(f.owner(),()->{
                    try {return new TransactionTemplate(transactions).execute(tx->{
                        secondPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));entered.countDown();
                        secondAction.get();return "APPLIED";
                    });}catch(AppException e){return e.getErrorCode().name();}
                }));
                assertThat(entered.await(10,TimeUnit.SECONDS)).isTrue();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);boolean blocked=false;
                while(System.nanoTime()<deadline) {
                    blocked=Boolean.TRUE.equals(jdbc.queryForObject("select ? = any(pg_blocking_pids(?))",Boolean.class,firstPid.get(),secondPid.get()));
                    if(blocked)break;Thread.sleep(10);
                }
                assertThat(blocked).as("Writer really waits for the farm lock").isTrue();release.countDown();
                return List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
            }finally{release.countDown();}
        }
    }
    private WorkTaskDtos.CreateRequest assignment(Fixture f) {
        return decoder.create(json.valueToTree(Map.of("title","Race","scheduledAt","2090-01-01T10:00","busyUntil","2090-01-01T11:00","dueAt","2090-01-01T12:00","priority","NORMAL","assignedMembershipId",f.workerMember())));
    }
    @Test void disabledAssigneeWhileWaitingForFarmLockCannotReceiveAssignment() throws Exception {
        var f=committedFixture();
        assertThat(orderedRace(f,()->jdbc.update("update farm_memberships set status='DISABLED' where farm_id=? and id=?",f.farm(),f.workerMember()),
                ()->lifecycle.create(f.farm(),"after-disable",assignment(f)))).containsExactly("APPLIED","CONFLICT");
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,f.farm())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,f.farm())).isZero();
    }
    @Test void concurrentReassignmentWithSameVersionHasOneCommittedWinner() throws Exception {
        var f=committedFixture();var task=as(f.owner(),()->lifecycle.create(f.farm(),"initial",assignment(f)));
        var first=new WorkTaskDtos.PatchRequest(0,null,null,false,null,null,null,f.ownerMember(),null);
        var second=new WorkTaskDtos.PatchRequest(0,null,null,false,null,null,null,f.ownerMember(),LocalDateTime.of(2090,1,1,11,30));
        assertThat(orderedRace(f,()->lifecycle.patch(f.farm(),task.id(),"move-1",first),
                ()->lifecycle.patch(f.farm(),task.id(),"move-2",second))).containsExactly("APPLIED","CONFLICT");
        assertThat(jdbc.queryForMap("select assigned_membership_id,version,planned_ends_at from work_tasks where id=?",task.id()))
                .containsEntry("assigned_membership_id",f.ownerMember()).containsEntry("version",1L);
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=? and state='RESERVED'",Integer.class,f.farm())).isEqualTo(1);
    }
    private FeedDtos.FeedSchedule unassigned(Fixture f) {
        return as(f.owner(),()->new TransactionTemplate(transactions).execute(tx->{
            UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
            jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,100,'ACTIVE')",barn,f.farm(),"Race "+barn);
            jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"Race hay "+type);
            return feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),new FeedDtos.ScheduleRequest(barn,null,type,BigDecimal.ONE,LocalTime.of(10,0),LocalDate.of(2090,1,1),null,FeedDtos.Frequency.DAILY,null,60));
        }));
    }
    private Map<String,Object> snapshot(Fixture f) {
        return Map.of("plans",jdbc.queryForList("select * from work_time_plans where farm_id=? order by id",f.farm()),
                "rounds",jdbc.queryForList("select * from work_execution_rounds where farm_id=? order by id",f.farm()),
                "sources",jdbc.queryForList("select * from feeding_schedules where farm_id=? order by id",f.farm()),
                "slots",jdbc.queryForList("select * from work_time_slots where farm_id=? order by id",f.farm()),
                "history",jdbc.queryForList("select * from work_time_plan_history where farm_id=? order by id",f.farm()),
                "audit",jdbc.queryForList("select * from operations_audit_logs where farm_id=? order by id",f.farm()),
                "sync",jdbc.queryForList("select * from sync_change_logs where farm_id=? order by sequence",f.farm()),
                "receipts",jdbc.queryForList("select * from cattle_command_receipts where farm_id=? order by route,command_key",f.farm()));
    }
    @Test void rejectedSplitLeavesCommittedPlansSlotsSourcesAndReceiptsUnchanged() {
        var f=committedFixture();var a=unassigned(f);var b=unassigned(f);
        var round=as(f.owner(),()->times.createRound(f.farm(),"round",new WorkTimeDtos.RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),LocalDate.of(2090,1,1),f.workerMember())));
        var before=snapshot(f);
        var split=new WorkTimeDtos.SplitRequest(1L,LocalDate.of(2090,1,2),List.of(
                new WorkTimeDtos.Placement(a.id(),2L,f.workerMember(),LocalTime.of(10,0),60),
                new WorkTimeDtos.Placement(b.id(),2L,f.workerMember(),LocalTime.of(10,30),60)));
        assertThatThrownBy(()->as(f.owner(),()->times.splitRound(f.farm(),round.round().id(),"split",split))).isInstanceOf(WorkTimeConflictException.class);
        assertThat(snapshot(f)).isEqualTo(before);
    }
    @Test void recoverableExclusionAllowsHealthyTaskAuditAndReceiptToCommit() {
        var f=committedFixture();var a=unassigned(f);var b=unassigned(f);var c=unassigned(f);
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.queryForObject("select id from farms where id=? for update",UUID.class,f.farm());
            for(var source:List.of(a,b,c)) {
                var ref=new WorkTimeDtos.SourceRef(WorkTaskDtos.SourceType.FEEDING,source.id());var old=timeRepository.planForSource(f.farm(),ref).orElseThrow();
                LocalTime at=source.id().equals(c.id())?LocalTime.of(12,0):source.id().equals(b.id())?LocalTime.of(10,30):LocalTime.of(10,0);
                // Controlled inconsistent legacy fixture, bypassing application preflight deliberately.
                timeRepository.savePlan(new WorkTimeDtos.Plan(old.id(),f.farm(),ref,f.workerMember(),new WorkTimeDtos.Rule(LocalDate.of(2090,1,1),null,at,60,true),LocalDate.of(2090,1,1),old.version(),null),old.version());
                jdbc.update("update feeding_schedules set assigned_membership_id=?,scheduled_time=? where farm_id=? and id=?",f.workerMember(),at,f.farm(),source.id());
            }
        });
        var result=as(f.owner(),()->materializer.materialize(f.farm(),"recoverable",new MaterializeRequest(LocalDate.of(2090,1,2),LocalDate.of(2090,1,2))));
        assertThat(result.createdTasks()).isEqualTo(3);assertThat(result.issuesTotal()).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and timing_state='RESERVED'",Integer.class,f.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and timing_state='REPLAN_REQUIRED'",Integer.class,f.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=? and command_key='recoverable'",Integer.class,f.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from operations_audit_logs where farm_id=? and source_type='WORK_TASK' and action='CREATE'",Integer.class,f.farm())).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and work_time_event_key is not null",Integer.class,f.farm())).isEqualTo(1);
        as(f.owner(),()->materializer.materialize(f.farm(),"repeat",new MaterializeRequest(LocalDate.of(2090,1,2),LocalDate.of(2090,1,2))));
        assertThat(jdbc.queryForObject("select count(*) from notifications where farm_id=? and work_time_event_key is not null",Integer.class,f.farm())).isEqualTo(1);
    }
}
