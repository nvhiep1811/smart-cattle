package com.smartcattle.core_service;

import com.smartcattle.core_service.domain.operations.feed.FeedDtos.ScheduleRequest;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.SchedulePatch;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos.FeedSchedule;
import com.smartcattle.core_service.domain.operations.shared.OperationsRepository.Table;
import java.util.List;
import java.time.LocalDateTime;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@Transactional
class WorkTimeSourceIntegrationTest extends WorkTaskTestSupport {
    @Autowired FeedService feeding;
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    @Autowired CareService care;
    @Autowired VaccinationService vaccination;

    private ScheduleRequest feedingRequest(Fixture f, UUID member) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Barn',100,'ACTIVE')",barn,f.farm());
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",type,f.farm());
        return json.convertValue(Map.of("barnId",barn,"feedTypeId",type,"plannedQuantity",1,
                "scheduledTime","23:30","startDate","2090-01-01","frequency","DAILY",
                "assignedMembershipId",member,"durationMinutes",90),ScheduleRequest.class);
    }
    @Test void dailyRuleIsStoredBeforeSubsequentFutureOccurrencesMaterialize() {
        var f=fixture();var request=feedingRequest(f,f.workerMember());
        assertThatCode(()->as(f.owner(),()->feeding.createSchedule(f.farm(),UUID.randomUUID().toString(),request))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select count(*) from work_time_plans where farm_id=? and feeding_schedule_id is not null and daily and duration_minutes=90",Integer.class,f.farm()))
                .isEqualTo(1);
        // Existing create semantics produce the first business task, not every DAILY occurrence.
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }
    @Test void overnightDailyCollisionBeyondMaterializationHorizonDenied() {
        var f=fixture();var request=feedingRequest(f,f.workerMember());
        as(f.owner(),()->feeding.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
        assertThatThrownBy(()->as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(
                Map.of("title","Inspect","scheduledAt","2090-12-31T00:30","busyUntil","2090-12-31T01:00",
                        "dueAt","2090-12-31T02:00","priority","NORMAL","assignedMembershipId",f.workerMember()))))))
                .isInstanceOf(WorkTimeConflictException.class)
                .satisfies(failure->assertThat(((WorkTimeConflictException)failure).detail().reason()).isEqualTo(WorkTimeConflictException.Reason.OVERLAP));
    }
    @Test void sourcePlanningAlsoChecksConcreteReservationWithoutActiveAnalyticalOwner() {
        var f=fixture();
        var task=as(f.owner(),()->lifecycle.create(f.farm(),"slot",decoder.create(json.valueToTree(Map.of("title","Orphaned reservation","scheduledAt","2090-01-01T23:30","busyUntil","2090-01-02T00:30","dueAt","2090-01-02T01:00","priority","NORMAL","assignedMembershipId",f.workerMember())))));
        // Controlled stale evidence: do not let analytical status filtering erase a real reservation.
        jdbc.update("update work_tasks set status='CANCELLED' where farm_id=? and id=?",f.farm(),task.id());
        var request=feedingRequest(f,f.workerMember());
        assertThatThrownBy(()->as(f.owner(),()->feeding.createSchedule(f.farm(),"source",request)))
                .isInstanceOfSatisfying(WorkTimeConflictException.class,e->assertThat(e.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.OVERLAP));
    }
    @Test void sourceReadExposesApprovedTimingRatherThanRawTableOnly() {
        var f=fixture(); var request=feedingRequest(f,f.workerMember());
        var source=as(f.owner(),()->feeding.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
        var wire=json.valueToTree(as(f.owner(),()->feeding.get(f.farm(),source.id(),Table.FEED_SCHEDULE,FeedSchedule.class)));
        assertThat(wire.path("durationMinutes").asInt()).isEqualTo(90);
        assertThat(wire.path("timePlanVersion").asLong()).isEqualTo(1);
    }
    @Test void sourcePatchRequiresVersionOnlyWhenTimingActuallyChanges() {
        var f=fixture(); var source=as(f.owner(),()->feeding.createSchedule(f.farm(),UUID.randomUUID().toString(),feedingRequest(f,f.workerMember())));
        var quantity=json.convertValue(Map.of("plannedQuantity",2),SchedulePatch.class);
        var changed=as(f.owner(),()->feeding.patchSchedule(f.farm(),source.id(),UUID.randomUUID().toString(),quantity));
        assertThat(changed.timePlanVersion()).isEqualTo(1);
        var timing=json.convertValue(Map.of("durationMinutes",45,"expectedTimePlanVersion",1),SchedulePatch.class);
        changed=as(f.owner(),()->feeding.patchSchedule(f.farm(),source.id(),UUID.randomUUID().toString(),timing));
        assertThat(changed.timePlanVersion()).isEqualTo(2);
        assertThat(changed.durationMinutes()).isEqualTo(45);
        assertThat(jdbc.queryForMap("select timing_state,time_plan_version,planned_ends_at from work_tasks where farm_id=? and feeding_schedule_id=?",f.farm(),source.id()))
                .containsEntry("timing_state","RESERVED").containsEntry("time_plan_version",2L);
        assertThat(jdbc.queryForObject("select planned_ends_at from work_tasks where farm_id=? and feeding_schedule_id=?",LocalDateTime.class,f.farm(),source.id()))
                .isEqualTo(LocalDateTime.parse("2090-01-02T00:15:00"));
    }
    @Test void sourceReassignmentCannotSilentlyBypassUnknownLegacyWork() {
        var f=fixture(); var source=as(f.owner(),()->feeding.createSchedule(f.farm(),UUID.randomUUID().toString(),feedingRequest(f,f.ownerMember())));
        jdbc.update("insert into work_tasks(id,farm_id,title,priority,status,scheduled_at,due_at,assigned_membership_id,created_by) values (?,?,'Legacy','NORMAL','PLANNED','2090-01-01 23:30','2090-01-02 00:30',?,?)",UUID.randomUUID(),f.farm(),f.workerMember(),f.owner());
        var timing=json.convertValue(Map.of("assignedMembershipId",f.workerMember(),"expectedTimePlanVersion",1),SchedulePatch.class);
        assertThatThrownBy(()->as(f.owner(),()->feeding.patchSchedule(f.farm(),source.id(),UUID.randomUUID().toString(),timing)))
                .isInstanceOfSatisfying(WorkTimeConflictException.class,e->assertThat(e.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.UNVERIFIED));
    }
    private UUID cow(Fixture f) {
        UUID cow=UUID.randomUUID();
        jdbc.update("insert into cattle(id,farm_id,code,breed,sex,estimated_age_months) values (?,?,?,'Fixture','FEMALE',12)",cow,f.farm(),"wt"+cow);
        jdbc.update("insert into cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) values (?,?,?,'Fixture','2026-01-01',1,100,'Healthy',?)",
                UUID.randomUUID(),f.farm(),cow,f.owner());
        return cow;
    }
    private void conflictsWithStandalone(Fixture f) {
        assertThatThrownBy(()->as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(
                Map.of("title","Inspect","scheduledAt","2090-01-02T10:30","busyUntil","2090-01-02T11:00",
                        "dueAt","2090-01-02T12:00","priority","NORMAL","assignedMembershipId",f.workerMember()))))))
                .isInstanceOf(WorkTimeConflictException.class)
                .satisfies(failure->assertThat(((WorkTimeConflictException)failure).detail().reason()).isEqualTo(WorkTimeConflictException.Reason.OVERLAP));
    }
    @Test void careSourceUsesSameConflictPolicy() {
        var f=fixture(); UUID cow=cow(f);
        var request=json.convertValue(Map.of("cattleId",cow,"taskContent","Inspect","scheduledAt","2090-01-02T10:00",
                "priority","NORMAL","assignedMembershipId",f.workerMember(),"durationMinutes",60),CareDtos.ScheduleRequest.class);
        as(f.owner(),()->care.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
        conflictsWithStandalone(f);
    }
    @Test void vaccinationExplicitClockIsNotTheLegacyMidnightPlaceholder() {
        var f=fixture(); UUID cow=cow(f);
        var request=json.convertValue(Map.of("targetScope","CATTLE","cattleIds",List.of(cow),"vaccineName","Fixture vaccine",
                "preventedDisease","Fixture","plannedDosage","Fixture","scheduledDate","2090-01-02",
                "scheduledTime","10:00","durationMinutes",60,"assignedMembershipId",f.workerMember()),VaccinationDtos.ScheduleRequest.class);
        as(f.owner(),()->vaccination.createSchedule(f.farm(),UUID.randomUUID().toString(),request));
        conflictsWithStandalone(f);
    }
    @Test void plannedVaccinationClockPatchMovesTheTaskAndReservationTogether() {
        var f=fixture(); UUID cow=cow(f);
        var request=json.convertValue(Map.of("targetScope","CATTLE","cattleIds",List.of(cow),"vaccineName","Fixture vaccine",
                "preventedDisease","Fixture","plannedDosage","Fixture","scheduledDate","2090-01-02",
                "scheduledTime","10:00","durationMinutes",60,"assignedMembershipId",f.workerMember()),VaccinationDtos.ScheduleRequest.class);
        var source=as(f.owner(),()->vaccination.createSchedule(f.farm(),"create",request));
        var patch=json.convertValue(Map.of("scheduledTime","12:00","expectedTimePlanVersion",1),VaccinationDtos.SchedulePatch.class);
        as(f.owner(),()->vaccination.patchSchedule(f.farm(),source.id(),"patch",patch));
        assertThat(jdbc.queryForObject("select scheduled_at from work_tasks where farm_id=? and vaccination_schedule_id=?",LocalDateTime.class,f.farm(),source.id()))
                .isEqualTo(LocalDateTime.parse("2090-01-02T12:00:00"));
        assertThat(jdbc.queryForMap("select timing_state,time_plan_version from work_tasks where farm_id=? and vaccination_schedule_id=?",f.farm(),source.id()))
                .containsEntry("timing_state","RESERVED").containsEntry("time_plan_version",2L);
    }

    @Test void movingVaccinationToALaterDateReleasesSupersededReservation() {
        var f=fixture(); UUID cow=cow(f);
        var request=json.convertValue(Map.of("targetScope","CATTLE","cattleIds",List.of(cow),"vaccineName","Fixture vaccine",
                "preventedDisease","Fixture","plannedDosage","Fixture","scheduledDate","2090-01-02",
                "scheduledTime","10:00","durationMinutes",60,"assignedMembershipId",f.workerMember()),VaccinationDtos.ScheduleRequest.class);
        var source=as(f.owner(),()->vaccination.createSchedule(f.farm(),"create",request));
        as(f.owner(),()->vaccination.patchSchedule(f.farm(),source.id(),"move",json.convertValue(
                Map.of("scheduledDate","2090-01-03","expectedTimePlanVersion",1),VaccinationDtos.SchedulePatch.class)));
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=? and state='RESERVED' and occurrence_at::date='2090-01-02'",Integer.class,f.farm())).isZero();
        assertThatCode(()->as(f.owner(),()->lifecycle.create(f.farm(),"freed",decoder.create(json.valueToTree(
                Map.of("title","Freed old window","scheduledAt","2090-01-02T10:00","busyUntil","2090-01-02T11:00",
                        "dueAt","2090-01-02T12:00","priority","NORMAL","assignedMembershipId",f.workerMember())))))).doesNotThrowAnyException();
        as(f.owner(),()->vaccination.patchSchedule(f.farm(),source.id(),"cancel",json.convertValue(
                Map.of("status","CANCELLED"),VaccinationDtos.SchedulePatch.class)));
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots s join work_time_plans p on p.id=s.plan_id where s.farm_id=? and p.vaccination_schedule_id=? and s.state='RESERVED'",Integer.class,f.farm(),source.id())).isZero();
    }
}
