package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.RoundRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SplitRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Placement;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.MaterializeService;
import com.smartcattle.core_service.domain.operations.work.MaterializeDtos.MaterializeRequest;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThatCode;

@SpringBootTest
@Transactional
class WorkTimeActualAndReopenIntegrationTest extends WorkTaskTestSupport {
    @Autowired FeedService feeds;
    @Autowired WorkService work;
    @Autowired WorkTimeService times;
    @Autowired OperationsClock clock;
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    @Autowired MaterializeService materializer;
    private FeedDtos.FeedSchedule schedule(Fixture f,UUID member,LocalDate date) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,100,'ACTIVE')",barn,f.farm(),"Actual "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"Hay "+type);
        return as(f.owner(),()->feeds.createSchedule(f.farm(),UUID.randomUUID().toString(),new FeedDtos.ScheduleRequest(barn,null,type,BigDecimal.ONE,LocalTime.of(10,0),date,null,FeedDtos.Frequency.DAILY,member,60)));
    }
    private FeedDtos.FeedLog log(Fixture f,FeedDtos.FeedSchedule s,LocalDate date) {
        return as(f.owner(),()->feeds.createLog(f.farm(),UUID.randomUUID().toString(),new FeedDtos.LogRequest(s.barnId(),null,s.feedTypeId(),s.id(),date.atTime(10,0),BigDecimal.ONE,date.atTime(12,0),null)));
    }
    @Test void dailyCompletionReleasesOnlyPerformedOccurrenceAndVoidDoesNotReclaim() {
        var f=fixture();var day=clock.now().toLocalDate().minusDays(2);var s=schedule(f,f.workerMember(),day);var actual=log(f,s,day);
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=?",Integer.class,f.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.atTime(10,0))).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.plusDays(1).atTime(10,0))).isEqualTo("RESERVED");
        as(f.owner(),()->feeds.voidLog(f.farm(),actual.id(),"void",new FeedDtos.VoidRequest("Incorrect record")));
        assertThat(jdbc.queryForMap("select status,timing_state from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",f.farm(),s.id(),day.atTime(10,0)))
                .containsEntry("status","PLANNED").containsEntry("timing_state","REPLAN_REQUIRED");
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.atTime(10,0))).isEqualTo("RELEASED");
    }
    @Test void roundWaitsForUnmaterializedSourceBeforeReleasingSharedOccurrence() {
        var f=fixture();var day=clock.now().toLocalDate().minusDays(2);var a=schedule(f,null,day);var b=schedule(f,null,day);
        as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),day,f.workerMember())));
        // The second child's task may be missing before a scheduler pass; the source still owes work.
        jdbc.update("delete from work_tasks where farm_id=? and feeding_schedule_id=?",f.farm(),b.id());
        log(f,a,day);
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=? and occurrence_at=?",Integer.class,f.farm(),day.atTime(10,0))).isEqualTo(1);
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.atTime(10,0))).isEqualTo("RESERVED");
        log(f,b,day);
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.atTime(10,0))).isEqualTo("RELEASED");
    }
    @Test void cancellationOfUnmaterializedLastChildReleasesSharedReservationAndPublishesSibling() {
        var f=fixture();var day=clock.now().toLocalDate().minusDays(2);var a=schedule(f,null,day);var b=schedule(f,null,day);
        as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),day,f.workerMember())));
        jdbc.update("delete from work_tasks where farm_id=? and feeding_schedule_id=?",f.farm(),b.id());
        log(f,a,day);
        as(f.owner(),()->feeds.patchSchedule(f.farm(),b.id(),"cancel",json.convertValue(Map.of("status","CANCELLED"),FeedDtos.SchedulePatch.class)));
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),day.atTime(10,0))).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("select timing_state from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",String.class,f.farm(),a.id(),day.atTime(10,0))).isEqualTo("RELEASED");
    }
    @Test void standaloneActualCompletionAndCancellationReleaseTheirOwnSlots() {
        var f=fixture();var at=clock.now().minusDays(1).withHour(8).withMinute(0).withSecond(0).withNano(0);
        var task=as(f.owner(),()->lifecycle.create(f.farm(),"one",decoder.create(json.valueToTree(Map.of("title","Late","scheduledAt",at.toString(),"busyUntil",at.plusHours(1).toString(),"dueAt",at.plusHours(2).toString(),"priority","NORMAL","assignedMembershipId",f.workerMember())))));
        as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new WorkTaskDtos.VersionRequest(0)));
        var completed=as(f.worker(),()->lifecycle.complete(f.farm(),task.id(),"done",new WorkTaskDtos.CompleteRequest(1,"Done late")));
        assertThat(completed.timingState().name()).isEqualTo("RELEASED");
        assertThat(jdbc.queryForObject("select state from work_time_slots where id=?",String.class,task.timeSlotId())).isEqualTo("RELEASED");
        var other=as(f.owner(),()->lifecycle.create(f.farm(),"two",decoder.create(json.valueToTree(Map.of("title","Cancel","scheduledAt",at.toString(),"busyUntil",at.plusHours(1).toString(),"dueAt",at.plusHours(2).toString(),"priority","NORMAL","assignedMembershipId",f.workerMember())))));
        var cancelled=as(f.owner(),()->lifecycle.cancel(f.farm(),other.id(),"cancel",new WorkTaskDtos.CancelRequest(0,"Not needed")));
        assertThat(cancelled.timingState().name()).isEqualTo("RELEASED");
    }
    @Test void reopenedOccurrenceIsUnverifiedForOtherAssignmentsUntilExplicitRepair() {
        var f=fixture();var day=clock.now().toLocalDate().minusDays(2);var s=schedule(f,f.workerMember(),day);var actual=log(f,s,day);
        as(f.owner(),()->feeds.voidLog(f.farm(),actual.id(),"void",new FeedDtos.VoidRequest("Incorrect record")));
        assertThatThrownBy(()->as(f.owner(),()->lifecycle.create(f.farm(),"competing",decoder.create(json.valueToTree(Map.of("title","Competing","scheduledAt",day.atTime(10,0).toString(),"busyUntil",day.atTime(11,0).toString(),"dueAt",day.atTime(12,0).toString(),"priority","NORMAL","assignedMembershipId",f.workerMember()))))))
                .isInstanceOf(WorkTimeConflictException.class).satisfies(e->assertThat(((WorkTimeConflictException)e).detail().reason().name()).isEqualTo("UNVERIFIED"));
    }
    @Test void futureSplitDoesNotRejectEarlierActualUsingItsApprovedClockAndAssignment() {
        var f=fixture();var day=clock.now().toLocalDate().minusDays(3);var a=schedule(f,null,day);var b=schedule(f,null,day);
        var round=as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),day,f.workerMember())));
        as(f.owner(),()->times.splitRound(f.farm(),round.round().id(),"split",new SplitRequest(1L,day.plusDays(1),List.of(
                new Placement(a.id(),2L,f.workerMember(),LocalTime.of(12,0),60),new Placement(b.id(),2L,f.workerMember(),LocalTime.of(13,0),60)))));
        assertThatCode(()->log(f,a,day)).doesNotThrowAnyException();
        assertThatCode(()->log(f,b,day)).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=? and occurrence_at=? and status='ACTIVE'",Integer.class,f.farm(),day.atTime(10,0))).isEqualTo(2);
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and round_id=? and occurrence_at=?",String.class,f.farm(),round.round().id(),day.atTime(10,0))).isEqualTo("RELEASED");
    }
    @Test void workerMaterializationUsesPriorApprovedAssignmentNotLatestRawMember() {
        var f=fixture();var day=LocalDate.of(2090,1,1);var a=schedule(f,null,day);var b=schedule(f,null,day);
        var round=as(f.owner(),()->times.createRound(f.farm(),"round",new RoundRequest(List.of(a.id(),b.id()),Map.of(a.id(),1L,b.id(),1L),day,f.workerMember())));
        as(f.owner(),()->times.splitRound(f.farm(),round.round().id(),"split",new SplitRequest(1L,day.plusDays(1),List.of(
                new Placement(a.id(),2L,f.ownerMember(),LocalTime.of(12,0),60),new Placement(b.id(),2L,f.workerMember(),LocalTime.of(13,0),60)))));
        jdbc.update("delete from work_tasks where farm_id=? and scheduled_at::date between ? and ?",f.farm(),day,day.plusDays(1));
        var result=as(f.worker(),()->materializer.materialize(f.farm(),"history",new MaterializeRequest(day,day.plusDays(1))));
        assertThat(result.createdTasks()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and scheduled_at=? and assigned_membership_id=? and timing_state='RESERVED'",Integer.class,f.farm(),day.atTime(10,0),f.workerMember())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and assigned_membership_id=?",Integer.class,f.farm(),f.ownerMember())).isZero();
    }
}
