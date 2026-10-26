package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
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
class WorkTimeSourceRepairIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkTimeService times;
    @Autowired JsonMapper json;
    @Autowired WorkTaskRequestDecoder decoder;
    private UUID barn(Fixture f) {
        UUID id=UUID.randomUUID();jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Fixture',100,'ACTIVE')",id,f.farm());return id;
    }
    @Test void repairCareKeepsTaskIdentityAndHistoricalStatus() {
        var f=fixture();UUID source=UUID.randomUUID(),task=UUID.randomUUID(),barn=barn(f);
        jdbc.update("insert into care_schedules(id,farm_id,barn_id,task_content,scheduled_at,priority,assigned_membership_id,status,created_by) values (?,?,?,'Fixture','2026-01-01 08:00','NORMAL',?,'PLANNED',?)",source,f.farm(),barn,f.workerMember(),f.owner());
        jdbc.update("insert into work_tasks(id,farm_id,care_schedule_id,scheduled_at,assigned_membership_id,status,created_by) values (?,?,?,'2026-01-01 08:00',?,'PLANNED',?)",task,f.farm(),source,f.workerMember(),f.owner());
        jdbc.update("update care_schedules set updated_at='2000-01-01T00:00:00Z' where farm_id=? and id=?",f.farm(),source);
        assertThatCode(()->as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.CARE,source),UUID.randomUUID().toString(),new TimingRequest(0L,60,null,null,null)))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select planned_ends_at::text from work_tasks where id=?",String.class,task)).isEqualTo("2026-01-01 09:00:00");
        assertThat(jdbc.queryForObject("select status from care_schedules where id=?",String.class,source)).isEqualTo("PLANNED");
        assertThat(jdbc.queryForObject("select updated_at>'2000-01-01T00:00:00Z'::timestamptz from care_schedules where farm_id=? and id=?",Boolean.class,f.farm(),source)).isTrue();
    }
    @Test void repairDateOnlyVaccinationDoesNotRewriteMidnightIdentity() {
        var f=fixture();UUID source=UUID.randomUUID(),task=UUID.randomUUID();
        jdbc.update("insert into vaccination_schedules(id,farm_id,target_scope,vaccine_name,prevented_disease,planned_dosage,scheduled_date,assigned_membership_id,status,created_by) values (?,?,'FARM','Fixture','Fixture','Fixture','2026-01-01',?,'PLANNED',?)",source,f.farm(),f.workerMember(),f.owner());
        jdbc.update("insert into work_tasks(id,farm_id,vaccination_schedule_id,scheduled_at,assigned_membership_id,status,created_by) values (?,?,?,'2026-01-01 00:00',?,'PLANNED',?)",task,f.farm(),source,f.workerMember(),f.owner());
        var request=json.convertValue(Map.of("expectedVersion",0,"durationMinutes",60,"scheduledTime","10:00"),TimingRequest.class);
        assertThatCode(()->as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.VACCINATION,source),UUID.randomUUID().toString(),request))).doesNotThrowAnyException();
        assertThat(jdbc.queryForObject("select scheduled_at::text from work_tasks where id=?",String.class,task)).isEqualTo("2026-01-01 00:00:00");
        assertThat(jdbc.queryForObject("select planned_starts_at::text from work_tasks where id=?",String.class,task)).isEqualTo("2026-01-01 10:00:00");
    }
    private UUID legacyDaily(Fixture f) {
        UUID source=UUID.randomUUID(),type=UUID.randomUUID(),barn=barn(f);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Hay','kg',1,'ACTIVE')",type,f.farm());
        jdbc.update("insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,frequency,assigned_membership_id,status,created_by) values (?,?,?,?,1,'10:00','2090-01-01','DAILY',?,'PLANNED',?)",source,f.farm(),barn,type,f.workerMember(),f.owner());return source;
    }
    @Test void legacyFeedingEffectiveDateDoesNotInventEarlierTiming() {
        var f=fixture();UUID source=legacyDaily(f);
        var request=json.convertValue(Map.of("expectedVersion",0,"durationMinutes",60,"effectiveFrom","2090-02-01"),TimingRequest.class);
        assertThatCode(()->as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.FEEDING,source),UUID.randomUUID().toString(),request))).doesNotThrowAnyException();
        assertThatThrownBy(()->as(f.owner(),()->lifecycle.create(f.farm(),UUID.randomUUID().toString(),decoder.create(json.valueToTree(Map.of(
                "title","Fixture","scheduledAt","2090-01-15T10:00","busyUntil","2090-01-15T11:00","dueAt","2090-01-15T12:00","priority","NORMAL","assignedMembershipId",f.workerMember()))))))
                .isInstanceOfSatisfying(WorkTimeConflictException.class,e->assertThat(e.detail().reason()).isEqualTo(WorkTimeConflictException.Reason.UNVERIFIED));
    }
}
