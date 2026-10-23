package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.work.MaterializeService;
import com.smartcattle.core_service.domain.operations.work.MaterializeDtos.MaterializeRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeRepository;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Plan;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.Rule;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@Transactional
class WorkTimeMaterializationIntegrationTest extends WorkTaskTestSupport {
    @Autowired MaterializeService materializer;
    @Autowired WorkTimeRepository times;
    @Autowired JsonMapper json;
    private UUID source(Fixture f,LocalTime clock,boolean known) {
        UUID barn=UUID.randomUUID(),type=UUID.randomUUID(),id=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,?,100,'ACTIVE')",barn,f.farm(),"Materialize "+barn);
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,?,'kg',1,'ACTIVE')",type,f.farm(),"Hay "+type);
        jdbc.update("insert into feeding_schedules(id,farm_id,barn_id,feed_type_id,planned_quantity,scheduled_time,start_date,end_date,frequency,assigned_membership_id,status,created_by) values (?,?,?,?,1,?,'2090-01-01','2090-01-01','ONCE',?,'PLANNED',?)",
                id,f.farm(),barn,type,clock,f.workerMember(),f.owner());
        if(known)times.savePlan(new Plan(UUID.randomUUID(),f.farm(),new SourceRef(SourceType.FEEDING,id),f.workerMember(),new Rule(LocalDate.of(2090,1,1),LocalDate.of(2090,1,1),clock,60,false),LocalDate.of(2090,1,1),0,null),0);
        return id;
    }
    @Test void conflictedOccurrenceIsVisibleAndHealthyNextItemCommits() {
        var f=fixture();source(f,LocalTime.of(10,0),true);source(f,LocalTime.of(10,30),true);source(f,LocalTime.of(12,0),true);
        var result=as(f.owner(),()->materializer.materialize(f.farm(),"conflict",new MaterializeRequest(LocalDate.of(2090,1,1),LocalDate.of(2090,1,1))));
        assertThat(result.createdTasks()).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and timing_state='RESERVED'",Integer.class,f.farm())).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from work_tasks where farm_id=? and timing_state='REPLAN_REQUIRED'",Integer.class,f.farm())).isEqualTo(1);
        assertThat(json.valueToTree(result).path("issuesTotal").asInt(-1)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from cattle_command_receipts where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }
    @Test void unknownLegacyNeverReceivesGuessedDurationOrReservation() {
        var f=fixture();source(f,LocalTime.of(10,0),false);
        var result=as(f.owner(),()->materializer.materialize(f.farm(),"unknown",new MaterializeRequest(LocalDate.of(2090,1,1),LocalDate.of(2090,1,1))));
        assertThat(result.createdTasks()).isEqualTo(1);
        assertThat(jdbc.queryForMap("select timing_state,planned_starts_at,planned_ends_at,time_slot_id from work_tasks where farm_id=?",f.farm()))
                .containsEntry("timing_state","UNSCHEDULED").containsEntry("planned_starts_at",null).containsEntry("planned_ends_at",null).containsEntry("time_slot_id",null);
        assertThat(json.valueToTree(result).path("issuesTotal").asInt(-1)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from work_time_slots where farm_id=?",Integer.class,f.farm())).isZero();
    }
}
