package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.SchedulePatch;
import com.smartcattle.core_service.common.exception.AppException;
import com.smartcattle.core_service.common.exception.ErrorCode;
import java.lang.reflect.InvocationTargetException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTimeLegacyAndRoundIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTimeService times;
    @Autowired FeedService feeds;
    @Autowired JsonMapper json;
    @Autowired WorkTaskRequestDecoder decoder;
    private FeedSchedule unassigned(Fixture f) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,100,'ACTIVE')",barn,f.farm(),"Fixture "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"Hay "+type);
        var request=json.convertValue(Map.of("barnId",barn,"feedTypeId",type,"plannedQuantity",1,"scheduledTime","10:00","startDate","2090-01-01","frequency","DAILY","durationMinutes",60),ScheduleRequest.class);
        return as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
    }
    private JsonNode invoke(Fixture f,String method,String requestName,UUID round,Map<String,Object> input) {
        try {
            Class<?> request=Class.forName("com.smartcattle.core_service.domain.operations.work.WorkTimeDtos$"+requestName);
            return as(f.owner(),()->{
                try {
                    Object result=round==null?times.getClass().getMethod(method,UUID.class,String.class,request).invoke(times,f.farm(),UUID.randomUUID().toString(),json.convertValue(input,request)):
                            times.getClass().getMethod(method,UUID.class,UUID.class,String.class,request).invoke(times,f.farm(),round,UUID.randomUUID().toString(),json.convertValue(input,request));
                    return json.valueToTree(result);
                } catch(InvocationTargetException e) {if(e.getCause() instanceof RuntimeException r)throw r;throw new AssertionError(e.getCause());}
                catch(ReflectiveOperationException e) {throw new AssertionError("Approved round command is missing",e);}
            });
        } catch(ClassNotFoundException e) {throw new AssertionError("Approved round request is missing",e);}
    }
    private Map<String,Object> groupInput(Fixture f,FeedSchedule a,FeedSchedule b) {
        return Map.of("feedingScheduleIds",List.of(a.id(),b.id()),"expectedPlanVersions",Map.of(a.id(),1,b.id(),1),"effectiveFrom","2090-01-01","assignedMembershipId",f.workerMember());
    }
    @Test void explicitGroupAssignsCompatibleUnassignedSourcesWithoutParallelBypass() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        jdbc.update("update feeding_schedules set updated_at='2000-01-01T00:00:00Z' where farm_id=?",f.farm());
        assertThatCode(()->invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(distinct execution_round_id) from work_time_plans where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans where farm_id=? and assigned_membership_id=?",Integer.class,f.farm(),f.workerMember())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from feeding_schedules where farm_id=? and updated_at>'2000-01-01T00:00:00Z'::timestamptz",Integer.class,f.farm())).isEqualTo(2);
    }
    @Test void groupedRoundStillConflictsWithUnrelatedWork() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(Map.of("title","Other","scheduledAt","2090-01-01T10:30","busyUntil","2090-01-01T11:30","dueAt","2090-01-01T12:00","priority","NORMAL","assignedMembershipId",f.workerMember())))));
        assertThatThrownBy(()->invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b))).isInstanceOf(WorkTimeConflictException.class);
    }
    @Test void overlappingSplitPlacementsAreRejectedAsOneAtomicPlan() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        assertThatCode(()->invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b))).doesNotThrowAnyException();
        UUID round=jdbc.queryForObject("select id from work_execution_rounds where farm_id=?",UUID.class,f.farm());
        var input=Map.<String,Object>of("expectedVersion",1,"effectiveFrom","2090-01-01","placements",List.of(
                Map.of("feedingScheduleId",a.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","10:00","durationMinutes",60),
                Map.of("feedingScheduleId",b.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","10:30","durationMinutes",60)));
        assertThatThrownBy(()->invoke(f,"splitRound","SplitRequest",round,input)).isInstanceOf(WorkTimeConflictException.class);
    }
    @Test void adjacentSplitPlacementsHaveIndependentVersionedPlans() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        assertThatCode(()->invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b))).doesNotThrowAnyException();
        UUID round=jdbc.queryForObject("select id from work_execution_rounds where farm_id=?",UUID.class,f.farm());
        var input=Map.<String,Object>of("expectedVersion",1,"effectiveFrom","2090-01-01","placements",List.of(
                Map.of("feedingScheduleId",a.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","10:00","durationMinutes",60),
                Map.of("feedingScheduleId",b.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","11:00","durationMinutes",60)));
        assertThatCode(()->invoke(f,"splitRound","SplitRequest",round,input)).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans where farm_id=? and execution_round_id is null and version=3",Integer.class,f.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select version from work_execution_rounds where id=?",Long.class,round)).isEqualTo(2);
    }

    @Test void cancelledChildCanDetachWhileRemainingChildGetsANewPlacement() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b));
        UUID round=jdbc.queryForObject("select id from work_execution_rounds where farm_id=?",UUID.class,f.farm());
        as(f.owner(),()->feeds.patchSchedule(f.farm(),b.id(),"cancel",json.convertValue(Map.of("status","CANCELLED"),SchedulePatch.class)));
        var input=Map.<String,Object>of("expectedVersion",1,"effectiveFrom","2090-01-01","placements",List.of(
                Map.of("feedingScheduleId",a.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","12:00","durationMinutes",60),
                Map.of("feedingScheduleId",b.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","10:00","durationMinutes",60)));
        assertThatCode(()->invoke(f,"splitRound","SplitRequest",round,input)).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans where farm_id=? and execution_round_id is not null",Integer.class,f.farm())).isZero();
        assertThat(jdbc.queryForObject("select status from feeding_schedules where farm_id=? and id=?",String.class,f.farm(),b.id())).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select scheduled_time::text from feeding_schedules where farm_id=? and id=?",String.class,f.farm(),a.id())).isEqualTo("12:00:00");
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=? and round_id=? and state='RESERVED'",Integer.class,f.farm(),round)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and feeding_schedule_id=? and timing_state='RESERVED'",Integer.class,f.farm(),b.id())).isZero();
    }

    @Test void cancelledSplitChildCannotBeRetimedOrResurrected() {
        var f=fixture();var a=unassigned(f);var b=unassigned(f);
        invoke(f,"createRound","RoundRequest",null,groupInput(f,a,b));
        UUID round=jdbc.queryForObject("select id from work_execution_rounds where farm_id=?",UUID.class,f.farm());
        as(f.owner(),()->feeds.patchSchedule(f.farm(),b.id(),"cancel",json.convertValue(Map.of("status","CANCELLED"),SchedulePatch.class)));
        var input=Map.<String,Object>of("expectedVersion",1,"effectiveFrom","2090-01-01","placements",List.of(
                Map.of("feedingScheduleId",a.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","12:00","durationMinutes",60),
                Map.of("feedingScheduleId",b.id(),"expectedPlanVersion",2,"assignedMembershipId",f.workerMember(),"scheduledTime","11:00","durationMinutes",60)));
        assertThatThrownBy(()->invoke(f,"splitRound","SplitRequest",round,input)).isInstanceOfSatisfying(AppException.class,
                failure->assertThat(failure.getErrorCode()).isEqualTo(ErrorCode.CONFLICT));
        assertThat(jdbc.queryForObject("select version from work_execution_rounds where id=?",Long.class,round)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans where farm_id=? and execution_round_id=? and version=2",Integer.class,f.farm(),round)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select status from feeding_schedules where farm_id=? and id=?",String.class,f.farm(),b.id())).isEqualTo("CANCELLED");
    }
}
