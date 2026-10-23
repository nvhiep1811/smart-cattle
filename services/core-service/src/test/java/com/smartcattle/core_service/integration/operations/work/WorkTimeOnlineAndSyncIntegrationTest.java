package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.WorkService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.VersionRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.sync.bootstrap.SyncSnapshotProjectionReader;
import com.smartcattle.core_service.domain.sync.cursor.SyncCursorAccess.Binding;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.care.CareService;
import com.smartcattle.core_service.domain.operations.care.CareDtos;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationService;
import com.smartcattle.core_service.domain.operations.vaccination.VaccinationDtos;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class WorkTimeOnlineAndSyncIntegrationTest extends WorkTaskTestSupport {
    @Autowired WorkService work;
    @Autowired OperationsClock clock;
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired SyncSnapshotProjectionReader snapshots;
    @Autowired JsonMapper json;
    @Autowired FeedService feeding;
    @Autowired CareService care;
    @Autowired VaccinationService vaccination;
    @Test void lateExecutionWarningIsReadTimeOnlyAndNotTheDeadline() {
        var f=fixture();var now=clock.now().withNano(0);var start=now.minusHours(2);
        var task=as(f.owner(),()->lifecycle.create(f.farm(),"late",decoder.create(json.valueToTree(Map.of("title","Late","scheduledAt",start.toString(),"busyUntil",start.plusHours(1).toString(),"dueAt",now.plusHours(1).toString(),"priority","NORMAL","assignedMembershipId",f.workerMember())))));
        as(f.worker(),()->lifecycle.start(f.farm(),task.id(),"start",new VersionRequest(0)));
        var wire=json.valueToTree(as(f.worker(),()->work.get(f.farm(),task.id())));
        assertThat(wire.path("executionOverrun").asBoolean()).isTrue();
        assertThat(wire.path("deadlineOverdue").asBoolean()).isFalse();
        assertThat(wire.path("evaluatedAt").isTextual()).isTrue();
        assertThat(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and sequence=(select max(sequence) from sync_change_logs where farm_id=?)",String.class,f.farm(),f.farm()))
                .doesNotContain("executionOverrun","deadlineOverdue","evaluatedAt");
    }
    @Test void syncCapturedFactsMatchBootstrapAndChangeLog() {
        var f=fixture();var task=create(f);
        var binding=new Binding(f.farm(),f.worker(),f.workerMember(),UUID.randomUUID(),"FIELD_WORKER",0);
        var snapshot=snapshots.read(SyncSnapshotProjectionReader.Projection.WORK_TASK,binding,0,20).getFirst().data();
        var event=json.readTree(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_type='WORK_TASK'",String.class,f.farm()));
        for(String name:new String[]{"timeSlotId","timingState","plannedStartsAt","plannedEndsAt","timePlanVersion"}) {
            assertThat(snapshot.hasNonNull(name)).as("snapshot contains %s",name).isTrue();
            assertThat(event.get(name).toString()).as("event parity for %s",name).isEqualTo(snapshot.get(name).toString());
        }
        assertThat(event.path("timingState").asText()).isEqualTo("RESERVED");
    }
    @Test void sourcePlanFactsMatchBootstrapAndChangeLogForEveryScheduleType() {
        var f=fixture();UUID barn=UUID.randomUUID(),type=UUID.randomUUID(),cow=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'Fixture',10,'ACTIVE')",barn,f.farm());
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'Fixture','kg',1,'ACTIVE')",type,f.farm());
        jdbc.update("insert into cattle(id,farm_id,code,breed,sex,estimated_age_months) values (?,?,'Fixture','Fixture','FEMALE',12)",cow,f.farm());
        jdbc.update("insert into cattle_intake_records(id,farm_id,cattle_id,source,entry_date,purchase_price,initial_weight_kg,initial_health_status,created_by) values (?,?,?,'Fixture','2026-01-01',1,100,'Healthy',?)",UUID.randomUUID(),f.farm(),cow,f.owner());
        as(f.owner(),()->feeding.createSchedule(f.farm(),"feed",json.convertValue(Map.of("barnId",barn,"feedTypeId",type,"plannedQuantity",1,"scheduledTime","10:00","startDate","2090-01-02","frequency","DAILY","assignedMembershipId",f.workerMember(),"durationMinutes",30),FeedDtos.ScheduleRequest.class)));
        as(f.owner(),()->care.createSchedule(f.farm(),"care",json.convertValue(Map.of("cattleId",cow,"taskContent","Fixture","scheduledAt","2090-01-02T12:00","priority","NORMAL","assignedMembershipId",f.workerMember(),"durationMinutes",30),CareDtos.ScheduleRequest.class)));
        as(f.owner(),()->vaccination.createSchedule(f.farm(),"vax",json.convertValue(Map.of("targetScope","CATTLE","cattleIds",List.of(cow),"vaccineName","Fixture","preventedDisease","Fixture","plannedDosage","Fixture","scheduledDate","2090-01-02","scheduledTime","14:00","assignedMembershipId",f.workerMember(),"durationMinutes",30),VaccinationDtos.ScheduleRequest.class)));
        var binding=new Binding(f.farm(),f.worker(),f.workerMember(),UUID.randomUUID(),"FIELD_WORKER",0);
        for(var projection:List.of(SyncSnapshotProjectionReader.Projection.FEEDING_SCHEDULE,SyncSnapshotProjectionReader.Projection.CARE_SCHEDULE,SyncSnapshotProjectionReader.Projection.VACCINATION_SCHEDULE)) {
            var snapshot=snapshots.read(projection,binding,0,20).getFirst().data();
            var event=json.readTree(jdbc.queryForObject("select payload::text from sync_change_logs where farm_id=? and entity_type=?",String.class,f.farm(),projection.name()));
            for(String name:new String[]{"durationMinutes","timePlanVersion"}) {
                assertThat(snapshot.hasNonNull(name)).as("%s snapshot contains %s",projection,name).isTrue();
                assertThat(event.get(name).toString()).as("%s event parity for %s",projection,name).isEqualTo(snapshot.get(name).toString());
            }
            if(projection==SyncSnapshotProjectionReader.Projection.VACCINATION_SCHEDULE)assertThat(snapshot.path("scheduledTime").asText()).isEqualTo("14:00:00");
        }
    }
}
