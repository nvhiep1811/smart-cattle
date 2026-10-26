package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.domain.operations.shared.OperationsNotFoundException;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.ProgressRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.PatchRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CompleteRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.CancelRequest;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.care.CareDtos.RecordRequest;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import org.springframework.beans.factory.annotation.Autowired;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class WorkTaskLifecycleConcurrencyTest extends WorkTaskTestSupport {
    @Autowired WorkService sourceWork;
    @Autowired CareService care;
    @Autowired OperationsClock clock;
    private record SourceCare(UUID barn,UUID schedule,UUID task,LocalDateTime at) { }
    private SourceCare sourceCare(Fixture f) {
        return new TransactionTemplate(transactions).execute(tx->{
            UUID barn=UUID.randomUUID(),schedule=UUID.randomUUID();var at=clock.now().minusHours(1);
            jdbc.queryForObject("select id from farms where id=? for update",UUID.class,f.farm());
            jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,10,'ACTIVE')",barn,f.farm(),"Race barn "+barn);
            UUID cattle=UUID.randomUUID();
            jdbc.update("insert into cattle(id,farm_id,code,breed,sex,birth_date,barn_id) values (?,?,?,'Brahman','MALE','2024-01-01',?)",
                    cattle,f.farm(),"RACE-"+cattle,barn);
            jdbc.update("""
                    insert into cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by)
                    values (?,?,?,'Race fixture',?,0,100,'HEALTHY',?)
                    """,UUID.randomUUID(),f.farm(),cattle,at.toLocalDate(),f.owner());
            jdbc.update("""
                    insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by)
                    values (?,?,?,'Check barn',?,'NORMAL',?,'PLANNED',?)
                    """,schedule,f.farm(),barn,at,f.workerMember(),f.owner());
            sourceWork.occurrence(f.farm(),schedule,false,at,f.workerMember(),f.owner(),"PLANNED");
            UUID task=jdbc.queryForObject("select id from work_tasks where farm_id=? and care_schedule_id=?",UUID.class,f.farm(),schedule);
            return new SourceCare(barn,schedule,task,at);
        });
    }
    private UUID recordCare(Fixture f,SourceCare source) {
        return care.createRecord(f.farm(),UUID.randomUUID().toString(),
                new RecordRequest(source.barn(),null,source.schedule(),clock.now().minusMinutes(1),"Inspection","Done",null)).id();
    }
    private List<String> race(Fixture f,UUID firstUser,Supplier<?> firstAction,UUID secondUser,Supplier<?> secondAction) throws Exception {
        var held=new CountDownLatch(1);var release=new CountDownLatch(1);var secondEntered=new CountDownLatch(1);
        var firstPid=new AtomicInteger();var secondPid=new AtomicInteger();
        try(var executor=Executors.newFixedThreadPool(2)) {
            var first=executor.submit(()->as(firstUser,()->new TransactionTemplate(transactions).execute(tx->{
                jdbc.queryForObject("select id from farms where id=? for update",UUID.class,f.farm());
                firstPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));held.countDown();
                try { if(!release.await(10,TimeUnit.SECONDS))throw new IllegalStateException("Race timeout"); }
                catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IllegalStateException(ex);}
                firstAction.get();return "APPLIED";
            })));
            try {
                assertThat(held.await(10,TimeUnit.SECONDS)).isTrue();
                var second=executor.submit(()->as(secondUser,()->{
                    try {
                        return new TransactionTemplate(transactions).execute(tx->{
                            secondPid.set(jdbc.queryForObject("select pg_backend_pid()",Integer.class));secondEntered.countDown();
                            secondAction.get();return "APPLIED";
                        });
                    } catch(AppException ex){return ex.getErrorCode().name();}
                    catch(OperationsNotFoundException ex){return "NOT_FOUND";}
                }));
                assertThat(secondEntered.await(10,TimeUnit.SECONDS)).isTrue();
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);boolean blocked=false;
                while(System.nanoTime()<deadline) {
                    blocked=Boolean.TRUE.equals(jdbc.queryForObject("select ? = any(pg_blocking_pids(?))",Boolean.class,firstPid.get(),secondPid.get()));
                    if(blocked)break;Thread.sleep(10);
                }
                assertThat(blocked).as("Second transaction waits for the first farm lock").isTrue();release.countDown();
                return List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
            } finally { release.countDown(); }
        }
    }
    @Test void sameVersionCommandsSerializeAndOnlyOneWrites() throws Exception {
        var f=new TransactionTemplate(transactions).execute(tx->fixture());
        try {
            var task=create(f);
            assertThat(race(f,f.worker(),()->lifecycle.start(f.farm(),task.id(),"one",new VersionRequest(0)),
                    f.worker(),()->lifecycle.start(f.farm(),task.id(),"two",new VersionRequest(0)))).containsExactly("APPLIED","CONFLICT");
            assertThat(jdbc.queryForObject("select version from work_tasks where id=?",Long.class,task.id())).isEqualTo(1);
            assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,f.farm())).isEqualTo(2);
        } finally {cleanup(f);}
    }
    @Test void reassignmentWinsBeforeOldWorkerProgressAndHidesReceipt() throws Exception {
        var f=new TransactionTemplate(transactions).execute(tx->fixture());
        try {
            var task=create(f);as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new VersionRequest(0)));
            assertThat(race(f,f.owner(),()->lifecycle.patch(f.farm(),task.id(),"move",new PatchRequest(1,null,null,false,null,null,null,f.ownerMember())),
                    f.worker(),()->lifecycle.progress(f.farm(),task.id(),"progress",new ProgressRequest(1,40,"Observed"))))
                    .containsExactly("APPLIED","NOT_FOUND");
            assertThat(jdbc.queryForObject("select progress_percent from work_tasks where id=?",Integer.class,task.id())).isZero();
        } finally {cleanup(f);}
    }
    @Test void completionAndCancellationCannotBothWin() throws Exception {
        var f=new TransactionTemplate(transactions).execute(tx->fixture());
        try {
            var task=create(f);as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new VersionRequest(0)));
            assertThat(race(f,f.worker(),()->lifecycle.complete(f.farm(),task.id(),"done",new CompleteRequest(1,"Completed")),
                    f.owner(),()->lifecycle.cancel(f.farm(),task.id(),"cancel",new CancelRequest(1,"Cancelled"))))
                    .containsExactly("APPLIED","CONFLICT");
            assertThat(jdbc.queryForObject("select status from work_tasks where id=?",String.class,task.id())).isEqualTo("COMPLETED");
        } finally {cleanup(f);}
    }
    @Test void actualCareRecordAndProgressSerializeInEitherOrder() throws Exception {
        var f=new TransactionTemplate(transactions).execute(tx->fixture());
        try {
            var first=sourceCare(f);
            as(f.worker(),()->lifecycle.start(f.farm(),first.task(),"start-1",new VersionRequest(0)));
            assertThat(race(f,f.owner(),()->recordCare(f,first),f.worker(),
                    ()->lifecycle.progress(f.farm(),first.task(),"stale-progress",new ProgressRequest(1,40,"Too late"))))
                    .containsExactly("APPLIED","CONFLICT");
            assertThat(jdbc.queryForMap("select status,progress_percent,version from work_tasks where id=?",first.task()))
                    .containsEntry("status","COMPLETED").containsEntry("progress_percent",100).containsEntry("version",2L);

            var second=sourceCare(f);
            as(f.worker(),()->lifecycle.start(f.farm(),second.task(),"start-2",new VersionRequest(0)));
            assertThat(race(f,f.worker(),()->lifecycle.progress(f.farm(),second.task(),"progress-first",new ProgressRequest(1,40,"Checked")),
                    f.owner(),()->recordCare(f,second))).containsExactly("APPLIED","APPLIED");
            assertThat(jdbc.queryForMap("select status,progress_percent,version from work_tasks where id=?",second.task()))
                    .containsEntry("status","COMPLETED").containsEntry("progress_percent",100).containsEntry("version",3L);
            assertThat(jdbc.queryForObject("select count(*) from care_records where farm_id=?",Integer.class,f.farm())).isEqualTo(2);
            assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and entity_type='WORK_TASK' and entity_id=?",Integer.class,f.farm(),first.task())).isEqualTo(3);
            assertThat(jdbc.queryForObject("select count(*) from sync_change_logs where farm_id=? and entity_type='WORK_TASK' and entity_id=?",Integer.class,f.farm(),second.task())).isEqualTo(4);
        } finally {cleanup(f);}
    }
    @Test void failureAfterMutationRollsBackEveryTransactionalSideEffectAndAllowsRetry() {
        var f=new TransactionTemplate(transactions).execute(tx->fixture());
        try {
            var task=create(f);var before=snapshot(f);var row=jdbc.queryForMap("select * from work_tasks where id=?",task.id());
            assertThatThrownBy(()->as(f.owner(),()->new TransactionTemplate(transactions).execute(tx->{
                lifecycle.patch(f.farm(),task.id(),"retry",new PatchRequest(0,null,null,false,null,null,null,f.ownerMember()));
                throw new IllegalStateException("Simulated failure after domain/event/receipt writes");
            }))).isInstanceOf(IllegalStateException.class);
            assertThat(snapshot(f)).isEqualTo(before);assertThat(jdbc.queryForMap("select * from work_tasks where id=?",task.id())).isEqualTo(row);
            as(f.owner(),()->lifecycle.patch(f.farm(),task.id(),"retry",new PatchRequest(0,null,null,false,null,null,null,f.ownerMember())));
            assertThat(jdbc.queryForObject("select version from work_tasks where id=?",Long.class,task.id())).isEqualTo(1);
        } finally {cleanup(f);}
    }
    private Map<String,Object> snapshot(Fixture f) {
        return Map.of("audit",jdbc.queryForList("select * from operations_audit_logs where farm_id=? order by id",f.farm()),
                "notices",jdbc.queryForList("select * from notifications where farm_id=? order by id",f.farm()),
                "events",jdbc.queryForList("select * from sync_change_logs where farm_id=? order by sequence",f.farm()),
                "receipts",jdbc.queryForList("select * from cattle_command_receipts where farm_id=? order by route,command_key",f.farm()),
                "scopes",jdbc.queryForList("select id,sync_scope_version from farm_memberships where farm_id=? order by id",f.farm()));
    }
}
