package com.smartcattle.core_service.integration.operations.work;

import com.smartcattle.core_service.integration.operations.work.WorkTaskTestSupport.Fixture;

import com.smartcattle.core_service.domain.operations.feed.FeedDtos;
import com.smartcattle.core_service.domain.operations.feed.FeedService;
import com.smartcattle.core_service.domain.operations.shared.OperationsClock;
import com.smartcattle.core_service.domain.operations.work.MaterializeDtos.MaterializeRequest;
import com.smartcattle.core_service.domain.operations.work.MaterializeService;
import com.smartcattle.core_service.domain.operations.work.WorkTaskRequestDecoder;
import com.smartcattle.core_service.domain.operations.work.WorkTaskDtos.SourceType;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.SourceRef;
import com.smartcattle.core_service.domain.operations.work.WorkTimeDtos.TimingRequest;
import com.smartcattle.core_service.domain.operations.work.WorkTimeService;
import com.smartcattle.core_service.domain.operations.work.WorkTimeConflictException;
import com.smartcattle.core_service.domain.sync.push.SyncPushService;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Actual command and Sync transaction boundaries; no enclosing rollback-only test transaction. */
@SpringBootTest
class WorkTimeEndToEndIntegrationTest extends WorkTaskTestSupport {
    @Autowired FeedService feeds;
    @Autowired WorkTimeService times;
    @Autowired MaterializeService materializer;
    @Autowired OperationsClock clock;
    @Autowired SyncPushService push;
    @Autowired WorkTaskRequestDecoder decoder;
    @Autowired JsonMapper json;
    Fixture f;
    @AfterEach void cleanOwnedFixture() {
        if(f==null)return;
        new TransactionTemplate(transactions).executeWithoutResult(tx->{
            jdbc.update("delete from expense_records where farm_id=?",f.farm());
            jdbc.update("update work_tasks set time_slot_id=null,execution_round_id=null,planned_starts_at=null,planned_ends_at=null,timing_state='UNSCHEDULED' where farm_id=?",f.farm());
            for(String table:List.of("work_time_slots","work_time_plan_history","work_time_plans","work_execution_rounds","work_tasks","daily_feed_logs","feeding_schedules","feed_types"))jdbc.update("delete from "+table+" where farm_id=?",f.farm());
        });
        cleanup(f);
    }
    private Map<String,Object> standalone(LocalDateTime at,UUID member) {
        return Map.of("title","Explicit fixture","scheduledAt",at.toString(),"busyUntil",at.plusMinutes(30).toString(),"dueAt",at.plusHours(3).toString(),"priority","NORMAL","assignedMembershipId",member);
    }
    @Test void committedSourceSyncActualReleaseReopenConflictAndExplicitRepairWorkTogether() {
        f=new TransactionTemplate(transactions).execute(tx->fixture());
        UUID barn=UUID.randomUUID(),feed=UUID.randomUUID(),device=UUID.randomUUID();
        jdbc.update("insert into barns(id,farm_id,name,capacity,status) values (?,?,'E2E',10,'ACTIVE')",barn,f.farm());
        jdbc.update("insert into feed_types(id,farm_id,name,unit,reference_price,status) values (?,?,'E2E','kg',1,'ACTIVE')",feed,f.farm());
        jdbc.update("insert into sync_devices(id,user_id,farm_membership_id,installation_id,platform,app_version) values (?,?,?,?,'ANDROID','test')",device,f.worker(),f.workerMember(),UUID.randomUUID());
        var day=clock.now().toLocalDate().minusDays(2);var at=day.atTime(9,0);
        var source=as(f.owner(),()->feeds.createSchedule(f.farm(),"source",new FeedDtos.ScheduleRequest(barn,null,feed,BigDecimal.ONE,LocalTime.of(9,0),day,null,FeedDtos.Frequency.DAILY,f.workerMember(),60)));
        assertThatThrownBy(()->as(f.owner(),()->lifecycle.create(f.farm(),"future-conflict",decoder.create(json.valueToTree(standalone(at.plusDays(10),f.workerMember()))))))
                .isInstanceOf(WorkTimeConflictException.class);
        as(f.owner(),()->materializer.materialize(f.farm(),"materialize",new MaterializeRequest(day,day)));
        var batch=Map.of("deviceId",device,"operations",List.of(Map.of("operationId",UUID.randomUUID(),"type","FEED_LOG_CREATE","payload",Map.of("barnId",barn,"feedTypeId",feed,"scheduleId",source.id(),"occurrenceAt",at.toString(),"actualQuantity",1,"fedAt",at.plusHours(1).toString()))));
        var applied=as(f.worker(),()->push.push(f.farm(),json.writeValueAsBytes(batch)));
        assertThat(applied.results().getFirst().status()).isEqualTo("APPLIED");
        assertThat(as(f.worker(),()->push.push(f.farm(),json.writeValueAsBytes(batch))).results().getFirst().status()).isEqualTo("REPLAYED");
        assertThat(jdbc.queryForObject("select state from work_time_slots where farm_id=? and occurrence_at=?",String.class,f.farm(),at)).isEqualTo("RELEASED");
        var replacement=as(f.owner(),()->lifecycle.create(f.farm(),"replacement",decoder.create(json.valueToTree(standalone(at,f.workerMember())))));
        as(f.owner(),()->feeds.voidLog(f.farm(),applied.results().getFirst().resourceId(),"void",new FeedDtos.VoidRequest("Incorrect result")));
        assertThat(jdbc.queryForObject("select timing_state from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",String.class,f.farm(),source.id(),at)).isEqualTo("REPLAN_REQUIRED");
        var repair=new TimingRequest(1L,30,null,null,day);
        assertThatThrownBy(()->as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.FEEDING,source.id()),"repair-conflict",repair))).isInstanceOf(WorkTimeConflictException.class);
        as(f.owner(),()->lifecycle.patch(f.farm(),replacement.id(),"move-owner",decoder.patch(json.valueToTree(Map.of("expectedVersion",0,"assignedMembershipId",f.ownerMember())))));
        as(f.owner(),()->times.repairTiming(f.farm(),new SourceRef(SourceType.FEEDING,source.id()),"repair",repair));
        assertThat(jdbc.queryForObject("select timing_state from work_tasks where farm_id=? and feeding_schedule_id=? and scheduled_at=?",String.class,f.farm(),source.id(),at)).isEqualTo("RESERVED");
        assertThat(jdbc.queryForObject("select count(*) from daily_feed_logs where farm_id=?",Integer.class,f.farm())).isEqualTo(1);
    }
}
